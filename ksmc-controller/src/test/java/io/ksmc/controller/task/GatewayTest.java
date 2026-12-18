package io.ksmc.controller.task;

import static org.assertj.core.api.Assertions.assertThat;

import io.fabric8.kubernetes.api.model.ObjectMetaBuilder;
import io.ksmc.api.model.CloudService;
import io.ksmc.api.model.CloudServiceSpec;
import io.ksmc.api.model.CloudServiceStatus;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class GatewayTest {

    static CloudService proxy(String name, String address, CloudServiceStatus.Phase phase, int players) {
        CloudService s = new CloudService();
        s.setMetadata(new ObjectMetaBuilder().withName(name).build());
        s.setSpec(new CloudServiceSpec());
        CloudServiceStatus st = new CloudServiceStatus();
        st.phase = phase;
        st.address = address;
        st.onlinePlayers = players;
        s.setStatus(st);
        return s;
    }

    @Test
    void picksTheLeastLoadedProxyThatAcceptsPlayers() {
        CloudService stopping = proxy("p-3", "10.0.0.3:25565", CloudServiceStatus.Phase.Running, 0);
        stopping.getSpec().desiredState = CloudServiceSpec.DesiredState.Stopped;
        CloudService deleted = proxy("p-4", "10.0.0.4:25565", CloudServiceStatus.Phase.Running, 0);
        deleted.getMetadata().setDeletionTimestamp("2026-12-17T00:00:00Z");
        List<CloudService> all = List.of(
                proxy("p-1", "10.0.0.1:25565", CloudServiceStatus.Phase.Running, 30),
                proxy("p-2", "10.0.0.2:25565", CloudServiceStatus.Phase.Running, 12),
                stopping, deleted,
                proxy("p-5", "10.0.0.5:25565", CloudServiceStatus.Phase.Starting, 0));
        assertThat(new Gateway(() -> all, false).pick()).contains("10.0.0.2:25565");
        assertThat(new Gateway(List::of, false).pick()).isEmpty();
    }

    @Test
    void proxyProtocolHeadersRoundTrip() throws Exception {
        var src = new InetSocketAddress(InetAddress.getByName("203.0.113.7"), 51000);
        var dst = new InetSocketAddress(InetAddress.getByName("10.0.0.9"), 25565);
        var v2 = Gateway.ProxyHeader.read(new ByteArrayInputStream(Gateway.proxyV2(src, dst)));
        assertThat(v2.source()).isEqualTo(src);
        assertThat(v2.destination()).isEqualTo(dst);
        var v1 = Gateway.ProxyHeader.read(new ByteArrayInputStream(
                "PROXY TCP4 198.51.100.4 10.0.0.9 40000 25565\r\n".getBytes(StandardCharsets.US_ASCII)));
        assertThat(v1.source()).isEqualTo(new InetSocketAddress(InetAddress.getByName("198.51.100.4"), 40000));
        var v6 = new InetSocketAddress(InetAddress.getByName("2001:db8::1"), 1234);
        assertThat(Gateway.ProxyHeader.read(new ByteArrayInputStream(Gateway.proxyV2(v6, dst))).source()).isEqualTo(v6);
    }

    @Test
    void forwardsBytesBothWaysWithThePlayerAddress() throws Exception {
        List<InetSocketAddress> seen = new CopyOnWriteArrayList<>();
        try (ServerSocket backend = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
                ServerSocket front = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
            CompletableFuture.runAsync(() -> {
                try (Socket s = backend.accept()) {
                    InputStream in = s.getInputStream();
                    seen.add(Gateway.ProxyHeader.read(in).source());
                    byte[] hello = new DataInputStream(in).readNBytes(5);
                    OutputStream out = s.getOutputStream();
                    out.write(("echo:" + new String(hello, StandardCharsets.UTF_8)).getBytes(StandardCharsets.UTF_8));
                    out.flush();
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
            List<CloudService> all = List.of(proxy("p-1", "127.0.0.1:" + backend.getLocalPort(), CloudServiceStatus.Phase.Running, 0));
            Gateway gateway = new Gateway(() -> all, true);
            Thread.ofVirtual().start(() -> {
                try {
                    gateway.serve(front);
                } catch (Exception ignored) {
                    // fermé à la fin du test
                }
            });
            try (Socket player = new Socket("127.0.0.1", front.getLocalPort())) {
                OutputStream out = player.getOutputStream();
                out.write("PROXY TCP4 203.0.113.8 127.0.0.1 41000 25565\r\n".getBytes(StandardCharsets.US_ASCII));
                out.write("hello".getBytes(StandardCharsets.UTF_8));
                out.flush();
                player.setSoTimeout((int) TimeUnit.SECONDS.toMillis(5));
                byte[] reply = player.getInputStream().readNBytes(10);
                assertThat(new String(reply, StandardCharsets.UTF_8)).isEqualTo("echo:hello");
            }
            assertThat(seen).containsExactly(new InetSocketAddress(InetAddress.getByName("203.0.113.8"), 41000));
        }
    }

    @Test
    void taskServiceLeadsToTheGatewayAndTheDeploymentRunsTheControllerImage() {
        var task = ProxyExposureTest.task("""
                maxServiceCount: 3
                expose:
                  gateway: {replicas: 3}
                """);
        assertThat(ProxyExposure.build(task).getSpec().getSelector()).containsExactly(java.util.Map.entry("ksmc.io/gateway", "proxy"));
        var d = GatewayDeployment.build(task, "ghcr.io/reietsuu/ksmc-controller:1.0.0");
        assertThat(d.getMetadata().getName()).isEqualTo("proxy-gateway");
        assertThat(d.getSpec().getReplicas()).isEqualTo(3);
        var c = d.getSpec().getTemplate().getSpec().getContainers().get(0);
        assertThat(c.getImage()).isEqualTo("ghcr.io/reietsuu/ksmc-controller:1.0.0");
        assertThat(c.getArgs()).containsExactly("gateway");
        assertThat(d.getSpec().getTemplate().getMetadata().getLabels()).containsEntry("ksmc.io/gateway", "proxy");
        assertThat(d.getSpec().getTemplate().getSpec().getServiceAccountName()).isEqualTo("ksmc-gateway");
    }

    @Test
    void behindAShieldOnlyItsServersGetThroughWithThePlayerAddress() throws Exception {
        List<InetSocketAddress> seen = new CopyOnWriteArrayList<>();
        try (ServerSocket backend = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
                ServerSocket front = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
            CompletableFuture.runAsync(() -> {
                try (Socket s = backend.accept()) {
                    seen.add(Gateway.ProxyHeader.read(s.getInputStream()).source());
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
            List<CloudService> all = List.of(proxy("p-1", "127.0.0.1:" + backend.getLocalPort(), CloudServiceStatus.Phase.Running, 0));
            // le joueur de test vient de 127.0.0.1 : refusé par une liste qui ne le contient pas
            Gateway closed = new Gateway(() -> all, false, new GatewayShield("tcpshield", List.of()));
            Thread.ofVirtual().start(() -> serveQuietly(closed, front));
            try (Socket player = new Socket("127.0.0.1", front.getLocalPort())) {
                player.setSoTimeout(5_000);
                player.getOutputStream().write("PROXY TCP4 203.0.113.8 127.0.0.1 41000 25565\r\n".getBytes(StandardCharsets.US_ASCII));
                assertThat(player.getInputStream().read()).isEqualTo(-1);   // fermée sans réponse
            }
            assertThat(closed.rejectedConnections()).isEqualTo(1);
            assertThat(seen).isEmpty();
        }
        try (ServerSocket backend = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
                ServerSocket front = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
            CompletableFuture.runAsync(() -> {
                try (Socket s = backend.accept()) {
                    seen.add(Gateway.ProxyHeader.read(s.getInputStream()).source());
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
            List<CloudService> all = List.of(proxy("p-1", "127.0.0.1:" + backend.getLocalPort(), CloudServiceStatus.Phase.Running, 0));
            // l'anti-DDoS (ici 127.0.0.1) envoie l'adresse du joueur : elle passe au proxy, même sans proxyProtocol sur la task
            Gateway open = new Gateway(() -> all, false, new GatewayShield("", List.of("127.0.0.1/32")));
            Thread.ofVirtual().start(() -> serveQuietly(open, front));
            try (Socket player = new Socket("127.0.0.1", front.getLocalPort())) {
                player.getOutputStream().write("PROXY TCP4 203.0.113.8 127.0.0.1 41000 25565\r\n".getBytes(StandardCharsets.US_ASCII));
                player.getOutputStream().flush();
                long deadline = System.currentTimeMillis() + 5_000;
                while (seen.isEmpty() && System.currentTimeMillis() < deadline) {
                    Thread.sleep(20);
                }
            }
            assertThat(seen).containsExactly(new InetSocketAddress(InetAddress.getByName("203.0.113.8"), 41000));
        }
    }

    private static void serveQuietly(Gateway gateway, ServerSocket front) {
        try {
            gateway.serve(front);
        } catch (Exception ignored) {
            // fermé à la fin du test
        }
    }

    @Test
    void onTheNodePortOneGatewayPerNodeAndTheServiceStaysInside() {
        var task = ProxyExposureTest.task("""
                expose:
                  type: LoadBalancer
                  gateway:
                    replicas: 1
                    hostPort: 25565
                    shield: {provider: tcpshield, cidrs: ["203.0.113.0/24"]}
                """);
        assertThat(ProxyExposure.build(task).getSpec().getType()).isEqualTo("ClusterIP");
        var d = GatewayDeployment.build(task, "ghcr.io/reietsuu/ksmc-controller:1.1.0");
        var spec = d.getSpec().getTemplate().getSpec();
        assertThat(spec.getContainers().get(0).getPorts().get(0).getHostPort()).isEqualTo(25565);
        assertThat(spec.getAffinity().getPodAntiAffinity().getRequiredDuringSchedulingIgnoredDuringExecution().get(0).getTopologyKey())
                .isEqualTo("kubernetes.io/hostname");
        assertThat(d.getSpec().getStrategy().getRollingUpdate().getMaxSurge().getIntVal()).isZero();
        assertThat(spec.getContainers().get(0).getEnv()).anySatisfy(e -> {
            assertThat(e.getName()).isEqualTo("KSMC_GATEWAY_SHIELD_PROVIDER");
            assertThat(e.getValue()).isEqualTo("tcpshield");
        }).anySatisfy(e -> {
            assertThat(e.getName()).isEqualTo("KSMC_GATEWAY_SHIELD_CIDRS");
            assertThat(e.getValue()).isEqualTo("203.0.113.0/24");
        });

        var plain = GatewayDeployment.build(ProxyExposureTest.task("expose: {gateway: {}}"), "img");
        assertThat(plain.getSpec().getStrategy()).isNull();
        assertThat(plain.getSpec().getTemplate().getSpec().getAffinity()).isNull();
        assertThat(ProxyExposure.build(ProxyExposureTest.task("expose: {gateway: {}}")).getSpec().getType()).isEqualTo("LoadBalancer");
    }

    @Test
    void aBadShieldRangeIsRefusedBeforeTheGatewayIsTouched() {
        var task = ProxyExposureTest.task("""
                expose:
                  gateway:
                    shield: {cidrs: ["shield.example.com/24"]}
                """);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> GatewayDeployment.build(task, "img"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
