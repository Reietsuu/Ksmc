package io.ksmc.load;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.fabric8.kubernetes.api.model.Pod;
import io.fabric8.kubernetes.api.model.authentication.TokenRequestBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientBuilder;
import io.fabric8.kubernetes.client.Watcher;
import io.fabric8.kubernetes.client.WatcherException;
import io.ksmc.api.model.CloudService;
import io.ksmc.api.model.CloudServiceStatus.Phase;
import io.ksmc.api.model.ServiceTask;
import io.ksmc.bridge.BridgeEnv;
import io.ksmc.bridge.KsmcBridge;
import io.ksmc.bridge.Platform;
import io.ksmc.bridge.Router;
import io.ksmc.wire.bridge.ServiceInfo;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

/**
 * Essai de charge : vrais controller, NATS et API Kubernetes ; Pods simulés (kwok) et, pour chacun, un vrai {@link KsmcBridge} dans cette
 * JVM, authentifié avec le jeton de son Pod. Lancé par {@code scripts/load-kind.sh}.
 */
public final class LoadTest {
    private static final String NS = env("KSMC_NAMESPACE", "ksmc");
    private static final int SERVERS = Integer.parseInt(env("KSMC_LOAD_SERVERS", "200"));
    private static final int PROXIES = Integer.parseInt(env("KSMC_LOAD_PROXIES", "4"));
    private static final int PLAYERS = Integer.parseInt(env("KSMC_LOAD_PLAYERS", "2000"));
    private static final int HOLD_SECONDS = Integer.parseInt(env("KSMC_LOAD_HOLD", "120"));
    private static final int TASKS = 10;
    private static final String API = env("KSMC_LOAD_API", null);
    private static final String NATS = env("KSMC_LOAD_NATS", null);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Router.Permissions NONE = p -> false;

    private final KubernetesClient k8s = new KubernetesClientBuilder().build();
    private final HttpClient http = HttpClient.newHttpClient();
    private final ExecutorService workers = Executors.newFixedThreadPool(32);
    private final Map<String, Phase> phases = new ConcurrentHashMap<>();
    private final Map<String, Fake> services = new ConcurrentHashMap<>();
    private final AtomicInteger bridgeErrors = new AtomicInteger();
    private final List<String> errorSamples = Collections.synchronizedList(new ArrayList<>());
    private final List<String> failures = new ArrayList<>();
    private String token;

    /** Un service : son bridge et ses joueurs (proxies seulement). */
    private final class Fake implements Platform {
        final String name;
        final boolean proxy;
        final Map<String, OnlinePlayer> players = new ConcurrentHashMap<>();
        final AtomicInteger online = new AtomicInteger();
        final Map<String, Boolean> servers = new ConcurrentHashMap<>();
        KsmcBridge bridge;

        Fake(String name, boolean proxy) {
            this.name = name;
            this.proxy = proxy;
        }

        void start(String uid, String task) throws Exception {
            Pod pod = k8s.pods().inNamespace(NS).withName(name).get();
            String account = pod.getSpec().getServiceAccountName();
            String jwt = k8s.serviceAccounts().inNamespace(NS).withName(account).tokenRequest(new TokenRequestBuilder().withNewSpec()
                    .withAudiences("ksmc").withExpirationSeconds(7200L).withNewBoundObjectRef().withApiVersion("v1").withKind("Pod")
                    .withName(name).withUid(pod.getMetadata().getUid()).endBoundObjectRef().endSpec().build()).getStatus().getToken();
            Path file = Files.createTempFile("ksmc-load-", ".token");
            file.toFile().deleteOnExit();
            Files.writeString(file, jwt);
            BridgeEnv env = new BridgeEnv(NS, name, task, proxy ? "proxy" : "server", NATS, null, null, file.toFile(), null);
            bridge = new KsmcBridge(env, this);
            bridge.start();
        }

        public String name() {
            return "load";
        }

        public void log(String message) {
            if (!message.contains("connecté au cloud")) {
                bridgeErrors.incrementAndGet();
                if (errorSamples.size() < 10) {
                    errorSamples.add(name + " " + message);
                }
            }
        }

        public void registerServer(String server, String host, int port) {
            servers.put(server, true);
        }

        public void unregisterServer(String server) {
            servers.remove(server);
        }

        /** Un serveur ne remonte que le nombre de ses joueurs. */
        public List<OnlinePlayer> onlinePlayers() {
            return proxy ? new ArrayList<>(players.values())
                    : Collections.nCopies(Math.max(0, online.get()), new OnlinePlayer("-", "-", null, 0));
        }

        public boolean sendPlayer(String player, String server) {
            return true;
        }

        public boolean kickPlayer(String player, String reason) {
            log("expulsion inattendue : " + reason);
            return true;
        }

        public boolean messagePlayer(String player, String message) {
            return true;
        }

        public boolean titlePlayer(String player, String title, String subtitle) {
            return true;
        }

        public int maxPlayers() {
            return proxy ? PLAYERS : 100;
        }

        public String motd() {
            return "load";
        }

        public Double tps() {
            return 20.0;
        }
    }

    private record Player(String uuid, String name, Fake proxy) {
    }

    public static void main(String[] args) throws Exception {
        java.util.logging.Logger.getLogger("io.nats").setLevel(java.util.logging.Level.WARNING); // contrôle de flux, normal sous charge
        int code = new LoadTest().run();
        System.exit(code);
    }

    private int run() throws Exception {
        login();
        k8s.resources(CloudService.class).inNamespace(NS).watch(new Watcher<>() {
            public void eventReceived(Action action, CloudService s) {
                String name = s.getMetadata().getName();
                if (action == Action.DELETED) {
                    phases.remove(name);
                } else if (s.getStatus() != null && s.getStatus().phase != null) {
                    phases.put(name, s.getStatus().phase);
                    if (s.getStatus().phase == Phase.Running && !services.containsKey(name)) {
                        Fake f = new Fake(name, s.getSpec().task.equals("load-proxy"));
                        services.put(name, f);
                        workers.submit(() -> {
                            try {
                                f.start(s.getMetadata().getUid(), s.getSpec().task);
                            } catch (Exception e) {
                                f.log("démarrage : " + e);
                            }
                        });
                    }
                }
                if (action == Action.DELETED || s.getMetadata().getDeletionTimestamp() != null) {
                    Fake f = services.remove(name);
                    if (f != null && f.bridge != null) {
                        workers.submit(f.bridge::close);
                    }
                }
            }

            public void onClose(WatcherException cause) {
                if (cause != null) {
                    errorSamples.add("watch fermée : " + cause.getMessage());
                }
            }
        });
        int total = SERVERS + PROXIES;
        System.out.printf("# Essai de charge : %d serveurs, %d proxies, %d joueurs%n%n", SERVERS, PROXIES, PLAYERS);

        long start = System.nanoTime();
        // Joueurs Bedrock sur tous les proxies : un Service UDP par proxy (v0.12.0).
        task("load-proxy", "proxy", "velocity", PROXIES, """
                maxServiceCount: %d
                expose:
                  type: NodePort
                  bedrock: {advertiseAddresses: [203.0.113.10]}
                """.formatted(PROXIES));
        for (int i = 0; i < TASKS; i++) {
            task("load-" + i, "server", "paper", SERVERS / TASKS + (i < SERVERS % TASKS ? 1 : 0));
        }
        await("services Running", 900, () -> running() == total);
        measure("Démarrage de tous les services", start);
        await("serveurs vus par chaque proxy", 120, () -> allSeen(SERVERS));
        await("un Service UDP Bedrock par proxy", 60, () -> k8s.services().inNamespace(NS).list().getItems().stream()
                .filter(s -> s.getMetadata().getName().startsWith("load-proxy-") && s.getMetadata().getName().endsWith("-bedrock"))
                .map(s -> s.getSpec().getPorts().get(0).getNodePort()).distinct().count() == PROXIES);
        measure("… et tous vus par chaque proxy", start);
        usage("au repos");

        List<Fake> proxies = services.values().stream().filter(f -> f.proxy).toList();
        List<Player> players = new ArrayList<>();
        for (int i = 0; i < PLAYERS; i++) {
            players.add(new Player(UUID.randomUUID().toString(), "Bot" + i, proxies.get(i % proxies.size())));
        }
        start = System.nanoTime();
        List<Long> logins = Collections.synchronizedList(new ArrayList<>());
        for (Player p : players) {
            workers.submit(() -> {
                long t = System.nanoTime();
                String refused = p.proxy.bridge.admitPlayer(p.uuid, p.name, 770);
                if (refused != null) {
                    p.proxy.log("refus : " + refused);
                    return;
                }
                p.proxy.players.put(p.uuid, new Platform.OnlinePlayer(p.uuid, p.name, null, 770));
                p.proxy.bridge.playerLogin(p.uuid, p.name, 770);
                move(p);
                logins.add(System.nanoTime() - t);
            });
        }
        await("connexion des joueurs", 300, () -> logins.size() == PLAYERS);
        measure("Connexion des joueurs", start);
        percentiles("Connexion d'un joueur", logins);
        await("joueurs dans l'API", 60, () -> playersInApi() == PLAYERS);
        measure("… et tous visibles dans l'API", start);

        hold(players);
        if (playersInApi() != PLAYERS) {
            failures.add("joueurs dans l'API après le maintien : " + playersInApi() + " au lieu de " + PLAYERS);
        }

        List<String> victims = services.values().stream().filter(f -> !f.proxy).limit(SERVERS / 5).map(f -> f.name).toList();
        start = System.nanoTime();
        victims.forEach(v -> workers.submit(() -> k8s.pods().inNamespace(NS).withName(v).withGracePeriod(0).delete()));
        await("pannes vues", 60, () -> running() < total);
        await("retour des services", 600, () -> running() == total && allSeen(SERVERS));
        measure("Remplacement de " + victims.size() + " serveurs perdus d'un coup", start);

        start = System.nanoTime();
        k8s.resources(ServiceTask.class).inNamespace(NS).list().getItems().stream()
                .filter(t -> t.getMetadata().getName().startsWith("load-"))
                .forEach(t -> k8s.resource(t).delete());
        await("arrêt des services", 600, phases::isEmpty);
        measure("Arrêt de tous les services", start);

        System.out.printf("%n%d message(s) d'erreur des bridges%n", bridgeErrors.get());
        errorSamples.forEach(e -> System.out.println("- " + e));
        failures.forEach(f -> System.out.println("ÉCHEC : " + f));
        return failures.isEmpty() ? 0 : 1;
    }

    /** Charge continue : chaque joueur change de serveur une fois par minute, l'API est interrogée, les états se propagent. */
    private void hold(List<Player> players) throws Exception {
        List<Long> lists = new ArrayList<>();
        List<Long> playerLists = new ArrayList<>();
        List<Long> spread = new ArrayList<>();
        List<Long> switches = Collections.synchronizedList(new ArrayList<>());
        AtomicInteger next = new AtomicInteger();
        var timer = Executors.newSingleThreadScheduledExecutor();
        timer.scheduleAtFixedRate(() -> {
            Player p = players.get(next.getAndIncrement() % players.size());
            workers.submit(() -> {
                long t = System.nanoTime();
                move(p);
                switches.add(System.nanoTime() - t);
            });
        }, 0, 60_000_000L / Math.max(1, players.size()), TimeUnit.MICROSECONDS);
        Fake server = services.values().stream().filter(f -> !f.proxy).findFirst().orElseThrow();
        Fake proxy = players.getFirst().proxy;
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(HOLD_SECONDS);
        for (int i = 0; System.nanoTime() < end; i++) {
            lists.add(timed(() -> get("/api/v1/services?limit=500")));
            playerLists.add(timed(() -> get("/api/v1/players?limit=500")));
            String state = "etat-" + i;
            long t = System.nanoTime();
            server.bridge.setState(state);
            long limit = t + TimeUnit.SECONDS.toNanos(10);
            boolean seen = false;
            while (!seen && System.nanoTime() < limit) {
                ServiceInfo info = proxy.bridge.registry().get(server.name);
                seen = info != null && state.equals(info.state);
                Thread.sleep(1);
            }
            if (!seen) {
                failures.add("état " + state + " non propagé en 10 s");
            }
            spread.add(System.nanoTime() - t);
            Thread.sleep(500);
        }
        timer.shutdownNow();
        percentiles("API : liste des services", lists);
        percentiles("API : liste des joueurs", playerLists);
        percentiles("État d'un serveur vu par un proxy", spread);
        percentiles("Changement de serveur d'un joueur", switches);
        usage("avec les joueurs");
    }

    private void move(Player p) {
        Fake from = services.get(String.valueOf(serverOf(p)));
        List<Fake> servers = services.values().stream().filter(f -> !f.proxy).toList();
        Fake to = servers.get(ThreadLocalRandom.current().nextInt(servers.size()));
        if (from != null) {
            from.online.decrementAndGet();
        }
        to.online.incrementAndGet();
        p.proxy.players.put(p.uuid, new Platform.OnlinePlayer(p.uuid, p.name, to.name, 770));
        p.proxy.bridge.playerSwitch(p.uuid, p.name, to.name);
    }

    private static String serverOf(Player p) {
        Platform.OnlinePlayer o = p.proxy.players.get(p.uuid);
        return o == null ? null : o.server;
    }

    private void task(String name, String environment, String software, int count) {
        task(name, environment, software, count, "");
    }

    private void task(String name, String environment, String software, int count, String extra) {
        k8s.resource("""
                apiVersion: ksmc.io/v1alpha1
                kind: ServiceTask
                metadata: {name: %s, namespace: %s}
                spec:
                  environment: %s
                  software: {name: %s, version: latest}
                  memoryMb: 512
                  minServiceCount: %d
                  podTemplate:
                    spec:
                      nodeSelector: {type: kwok}
                      tolerations: [{key: kwok.x-k8s.io/node, operator: Exists}]
                %s""".formatted(name, NS, environment, software, count, extra.indent(2))).createOr(r -> r.update());
    }

    private long running() {
        return phases.values().stream().filter(p -> p == Phase.Running).count();
    }

    private boolean allSeen(int servers) {
        List<Fake> proxies = services.values().stream().filter(f -> f.proxy).toList();
        return proxies.size() == PROXIES && proxies.stream().allMatch(p -> p.servers.size() == servers)
                && services.values().stream().allMatch(f -> f.bridge != null && f.bridge.messaging() != null);
    }

    private int playersInApi() {
        try {
            JsonNode n = JSON.readTree(get("/api/v1/players?limit=500"));
            return n.has("total") ? n.get("total").asInt() : (n.isArray() ? n : n.path("items")).size();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    // ---- Mesures ---------------------------------------------------------------------------------

    private interface Call {
        Object run() throws Exception;
    }

    private static long timed(Call c) throws Exception {
        long t = System.nanoTime();
        c.run();
        return System.nanoTime() - t;
    }

    private static void measure(String what, long start) {
        System.out.printf("%-58s %8.1f s%n", what, (System.nanoTime() - start) / 1e9);
    }

    private static void percentiles(String what, List<Long> nanos) {
        long[] s = nanos.stream().mapToLong(Long::longValue).sorted().toArray();
        System.out.printf("%-58s médiane %6.0f ms, p95 %6.0f ms, max %6.0f ms (%d)%n", what, s[s.length / 2] / 1e6,
                s[(int) (s.length * 0.95)] / 1e6, s[s.length - 1] / 1e6, s.length);
    }

    /** Processeur et mémoire des Pods du plan de contrôle de Ksmc, d'après le kubelet. */
    private void usage(String when) throws Exception {
        Thread.sleep(15_000); // le kubelet rafraîchit ses mesures toutes les 10 s environ
        for (Pod pod : k8s.pods().inNamespace(NS).list().getItems()) {
            String name = pod.getMetadata().getName();
            if (!name.startsWith("ksmc-")) {
                continue;
            }
            for (JsonNode p : JSON.readTree(k8s.raw("/api/v1/nodes/" + pod.getSpec().getNodeName() + "/proxy/stats/summary")).path("pods")) {
                if (p.at("/podRef/name").asText().equals(name)) {
                    System.out.printf("%-58s %5.2f cœur, %5.0f Mio%n", "Consommation " + when + " : " + name.replaceFirst("-[0-9a-f]+-\\w{5}$", ""),
                            p.at("/cpu/usageNanoCores").asDouble() / 1e9, p.at("/memory/workingSetBytes").asDouble() / 1048576);
                }
            }
        }
    }

    private void await(String what, int seconds, BooleanSupplier condition) throws InterruptedException {
        long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > limit) {
                Map<Phase, Integer> count = new java.util.TreeMap<>();
                phases.values().forEach(p -> count.merge(p, 1, Integer::sum));
                errorSamples.forEach(e -> System.out.println("- " + e));
                throw new IllegalStateException("délai dépassé (" + seconds + " s) : " + what + " ; phases " + count + " ; vus "
                        + services.values().stream().filter(f -> f.proxy).map(f -> f.servers.size()).toList());
            }
            Thread.sleep(200);
        }
    }

    // ---- API REST --------------------------------------------------------------------------------

    private void login() throws Exception {
        String initial = new String(Base64.getDecoder().decode(k8s.secrets().inNamespace(NS).withName("ksmc-admin").get().getData()
                .get("password")), StandardCharsets.UTF_8);
        String chosen = "load-admin-password";
        HttpResponse<String> r = send("POST", "/api/v1/auth/login", Map.of("username", "admin", "password", initial));
        if (r.statusCode() == 200) {
            token = JSON.readTree(r.body()).get("accessToken").asText();
            r = send("POST", "/api/v1/auth/password", Map.of("currentPassword", initial, "newPassword", chosen));
        } else {
            r = send("POST", "/api/v1/auth/login", Map.of("username", "admin", "password", chosen));
        }
        token = JSON.readTree(r.body()).get("accessToken").asText();
        // Jeton d'API : la session expire après 15 minutes.
        token = JSON.readTree(send("POST", "/api/v1/auth/tokens", Map.of("name", "load-" + System.currentTimeMillis())).body()).get("token")
                .asText();
    }

    private String get(String path) throws Exception {
        HttpResponse<String> r = send("GET", path, null);
        if (r.statusCode() != 200) {
            throw new IllegalStateException(path + " : HTTP " + r.statusCode() + " " + r.body());
        }
        return r.body();
    }

    private HttpResponse<String> send(String method, String path, Object body) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(API + path)).timeout(Duration.ofSeconds(30))
                .header("Content-Type", "application/json").method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
        if (token != null) {
            b.header("Authorization", "Bearer " + token);
        }
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String env(String name, String fallback) {
        String v = System.getenv(name);
        if (v == null && fallback == null) {
            throw new IllegalArgumentException(name + " manquant : lancer scripts/load-kind.sh");
        }
        return v == null ? fallback : v;
    }
}
