package io.ksmc.controller.task;

import com.sun.net.httpserver.HttpServer;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientBuilder;
import io.fabric8.kubernetes.client.informers.SharedIndexInformer;
import io.ksmc.api.model.CloudService;
import io.ksmc.api.model.CloudServiceSpec;
import io.ksmc.api.model.CloudServiceStatus;
import io.ksmc.api.model.Ksmc;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.Comparator;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Répartiteur TCP devant les proxies d'une task ({@code expose.gateway}). Chaque connexion va au proxy prêt le moins rempli
 * (joueurs en ligne + connexions ouvertes par ce répartiteur depuis la dernière mise à jour), jamais à un proxy arrêté ou qui
 * s'arrête ; l'adresse du joueur est transmise en PROXY protocol v2.
 */
public final class Gateway {
    public static final int PORT = 25565;
    private static final Logger LOG = LoggerFactory.getLogger(Gateway.class);
    private static final byte[] V2_SIGNATURE = {0x0D, 0x0A, 0x0D, 0x0A, 0x00, 0x0D, 0x0A, 0x51, 0x55, 0x49, 0x54, 0x0A};

    private final Supplier<Collection<CloudService>> services;
    private final boolean acceptProxyProtocol;
    /** Anti-DDoS devant le répartiteur : seules ses adresses sont acceptées ({@code null} : toutes). */
    private final GatewayShield shield;
    private final java.util.concurrent.atomic.AtomicLong rejected = new java.util.concurrent.atomic.AtomicLong();
    private volatile long lastRejectLog;
    /** Connexions envoyées à un proxy, par adresse, en plus de ses joueurs connus. */
    private final Map<String, AtomicInteger> open = new ConcurrentHashMap<>();

    public Gateway(Supplier<Collection<CloudService>> services, boolean acceptProxyProtocol) {
        this(services, acceptProxyProtocol, null);
    }

    /** Avec un anti-DDoS, l'en-tête PROXY protocol de ses serveurs est toujours lu. */
    public Gateway(Supplier<Collection<CloudService>> services, boolean acceptProxyProtocol, GatewayShield shield) {
        this.services = services;
        this.acceptProxyProtocol = acceptProxyProtocol || shield != null;
        this.shield = shield;
    }

    public static void main(String[] args) throws IOException {
        Map<String, String> env = System.getenv();
        String namespace = env.get("KSMC_NAMESPACE");
        String task = env.get("KSMC_GATEWAY_TASK");
        KubernetesClient client = new KubernetesClientBuilder().build();
        SharedIndexInformer<CloudService> informer = client.resources(CloudService.class).inNamespace(namespace)
                .withLabel(Ksmc.LABEL_TASK, task).inform();
        GatewayShield shield = GatewayShield.fromEnv(env);
        if (shield != null) {
            shield.refreshEvery(java.time.Duration.ofHours(1));
            LOG.info("Anti-DDoS : seules les adresses de {} sont acceptées",
                    env.getOrDefault("KSMC_GATEWAY_SHIELD_PROVIDER", "").isBlank() ? "la liste de la task" : env.get("KSMC_GATEWAY_SHIELD_PROVIDER"));
        }
        Gateway gateway = new Gateway(informer.getStore()::list, Boolean.parseBoolean(env.get("KSMC_GATEWAY_ACCEPT_PROXY_PROTOCOL")), shield);
        HttpServer health = HttpServer.create(new InetSocketAddress(GatewayDeployment.HEALTH_PORT), 0);
        health.createContext("/healthz", ex -> respond(ex, 200, "ok"));
        health.createContext("/ready", ex -> {
            boolean ready = informer.hasSynced() && gateway.pick().isPresent();
            respond(ex, ready ? 200 : 503, ready ? "ok" : "no proxy ready");
        });
        health.start();
        LOG.info("Répartiteur de la task {} sur le port {}", task, PORT);
        gateway.serve(new ServerSocket(PORT, 512));
    }

    private static void respond(com.sun.net.httpserver.HttpExchange ex, int code, String body) throws IOException {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        ex.sendResponseHeaders(code, b.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(b);
        }
    }

    public void serve(ServerSocket server) throws IOException {
        while (!server.isClosed()) {
            Socket client = server.accept();
            Thread.ofVirtual().start(() -> handle(client));
        }
    }

    /** Proxy prêt le moins rempli. */
    Optional<String> pick() {
        return services.get().stream()
                .filter(Gateway::accepting)
                .map(s -> s.getStatus().address)
                .min(Comparator.comparingInt(this::load));
    }

    private int load(String address) {
        CloudService s = services.get().stream().filter(c -> c.getStatus() != null && address.equals(c.getStatus().address))
                .findFirst().orElse(null);
        int players = s == null || s.getStatus().onlinePlayers == null ? 0 : s.getStatus().onlinePlayers;
        return players + open.getOrDefault(address, new AtomicInteger()).get();
    }

    static boolean accepting(CloudService s) {
        CloudServiceStatus st = s.getStatus();
        return st != null && st.phase == CloudServiceStatus.Phase.Running && st.address != null
                && s.getMetadata().getDeletionTimestamp() == null
                && (s.getSpec() == null || s.getSpec().desiredState == CloudServiceSpec.DesiredState.Running);
    }

    /** Connexion hors de l'anti-DDoS : fermée sans rien lire ; un message par minute au plus. */
    private void reject(InetSocketAddress source) {
        long n = rejected.incrementAndGet();
        long now = System.currentTimeMillis();
        if (now - lastRejectLog >= 60_000) {
            lastRejectLog = now;
            LOG.warn("Anti-DDoS : connexion de {} refusée (hors de la liste autorisée ; {} refusée(s) depuis le démarrage)",
                    source.getAddress().getHostAddress(), n);
        }
    }

    long rejectedConnections() {
        return rejected.get();
    }

    private void handle(Socket client) {
        try (client) {
            client.setTcpNoDelay(true);
            client.setSoTimeout(10_000);
            InputStream in = client.getInputStream();
            InetSocketAddress source = (InetSocketAddress) client.getRemoteSocketAddress();
            InetSocketAddress destination = (InetSocketAddress) client.getLocalSocketAddress();
            if (shield != null && !shield.allows(source.getAddress())) {
                reject(source);
                return;
            }
            if (acceptProxyProtocol) {
                ProxyHeader h = ProxyHeader.read(in);
                if (h.source() != null) {
                    source = h.source();
                    destination = h.destination();
                }
            }
            client.setSoTimeout(0);
            Optional<String> target = pick();
            if (target.isEmpty()) {
                LOG.warn("Aucun proxy prêt : connexion de {} refusée", source);
                return;
            }
            String address = target.get();
            AtomicInteger counter = open.computeIfAbsent(address, a -> new AtomicInteger());
            counter.incrementAndGet();
            try (Socket backend = new Socket()) {
                int colon = address.lastIndexOf(':');
                backend.connect(new InetSocketAddress(address.substring(0, colon), Integer.parseInt(address.substring(colon + 1))), 5_000);
                backend.setTcpNoDelay(true);
                OutputStream toBackend = backend.getOutputStream();
                toBackend.write(proxyV2(source, destination));
                toBackend.flush();
                Thread up = Thread.ofVirtual().start(() -> pipe(in, toBackend, backend));
                pipe(backend.getInputStream(), client.getOutputStream(), client);
                up.join();
            } finally {
                counter.decrementAndGet();
            }
        } catch (IOException e) {
            LOG.debug("Connexion terminée : {}", e.toString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void pipe(InputStream in, OutputStream out, Socket target) {
        byte[] buf = new byte[16 * 1024];
        try {
            int n;
            while ((n = in.read(buf)) >= 0) {
                out.write(buf, 0, n);
                out.flush();
            }
        } catch (IOException ignored) {
            // l'autre côté a fermé
        } finally {
            try {
                target.shutdownOutput();
            } catch (IOException ignored) {
                // déjà fermé
            }
        }
    }

    /** En-tête PROXY protocol v2 (commande PROXY, TCP). */
    static byte[] proxyV2(InetSocketAddress source, InetSocketAddress destination) {
        InetAddress src = source.getAddress();
        InetAddress dst = destination.getAddress();
        boolean v4 = src instanceof Inet4Address && dst instanceof Inet4Address;
        byte[] s = v4 ? src.getAddress() : toV6(src);
        byte[] d = v4 ? dst.getAddress() : toV6(dst);
        int len = s.length * 2 + 4;
        ByteBuffer b = ByteBuffer.allocate(16 + len);
        b.put(V2_SIGNATURE).put((byte) 0x21).put((byte) (v4 ? 0x11 : 0x21)).putShort((short) len);
        b.put(s).put(d).putShort((short) source.getPort()).putShort((short) destination.getPort());
        return b.array();
    }

    private static byte[] toV6(InetAddress a) {
        byte[] raw = a.getAddress();
        if (raw.length == 16) {
            return raw;
        }
        byte[] v6 = new byte[16];
        v6[10] = (byte) 0xFF;
        v6[11] = (byte) 0xFF;
        System.arraycopy(raw, 0, v6, 12, 4);
        return v6;
    }

    /** En-tête PROXY reçu d'un load balancer externe (v1 texte ou v2 binaire). */
    record ProxyHeader(InetSocketAddress source, InetSocketAddress destination) {
        static ProxyHeader read(InputStream raw) throws IOException {
            DataInputStream in = new DataInputStream(raw);
            int first = in.readUnsignedByte();
            if (first == 'P') {
                StringBuilder line = new StringBuilder("P");
                int c;
                while ((c = in.read()) >= 0 && c != '\n') {
                    if (line.length() > 107) {
                        throw new IOException("PROXY v1 header too long");
                    }
                    line.append((char) c);
                }
                String[] f = line.toString().trim().split(" ");
                if (f.length < 6 || !f[0].equals("PROXY") || f[1].equals("UNKNOWN")) {
                    return new ProxyHeader(null, null);
                }
                return new ProxyHeader(new InetSocketAddress(InetAddress.getByName(f[2]), Integer.parseInt(f[4])),
                        new InetSocketAddress(InetAddress.getByName(f[3]), Integer.parseInt(f[5])));
            }
            byte[] sig = new byte[12];
            sig[0] = (byte) first;
            in.readFully(sig, 1, 11);
            if (!java.util.Arrays.equals(sig, V2_SIGNATURE)) {
                throw new IOException("expected a PROXY protocol header");
            }
            int verCmd = in.readUnsignedByte();
            int family = in.readUnsignedByte();
            int len = in.readUnsignedShort();
            byte[] body = new byte[len];
            in.readFully(body);
            if ((verCmd & 0x0F) != 1 || (family >> 4) == 0 || (family >> 4) > 2) {
                return new ProxyHeader(null, null);
            }
            int size = (family >> 4) == 1 ? 4 : 16;
            ByteBuffer b = ByteBuffer.wrap(body);
            byte[] s = new byte[size];
            byte[] d = new byte[size];
            b.get(s).get(d);
            int sp = Short.toUnsignedInt(b.getShort());
            int dp = Short.toUnsignedInt(b.getShort());
            return new ProxyHeader(new InetSocketAddress(InetAddress.getByAddress(s), sp), new InetSocketAddress(InetAddress.getByAddress(d), dp));
        }
    }
}
