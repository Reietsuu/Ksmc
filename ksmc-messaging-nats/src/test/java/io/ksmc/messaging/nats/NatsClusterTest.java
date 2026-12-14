package io.ksmc.messaging.nats;

import static org.assertj.core.api.Assertions.assertThat;

import io.ksmc.wire.messaging.Identity;
import io.nats.client.Connection;
import io.nats.client.Nats;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;

/** Streams et buckets répliqués sur un cluster NATS de trois serveurs. */
class NatsClusterTest {
    static final Network NETWORK = Network.newNetwork();
    static final List<GenericContainer<?>> SERVERS = new ArrayList<>();

    @BeforeAll
    static void start() {
        for (int i = 0; i < 3; i++) {
            SERVERS.add(new GenericContainer<>("nats:2.11-alpine").withNetwork(NETWORK).withNetworkAliases("n" + i)
                    .withCommand("-js", "--server_name", "n" + i, "--cluster_name", "c", "--cluster", "nats://0.0.0.0:6222",
                            "--routes", "nats://n0:6222,nats://n1:6222,nats://n2:6222").withExposedPorts(4222));
        }
        SERVERS.parallelStream().forEach(GenericContainer::start);
    }

    @AfterAll
    static void stop() {
        SERVERS.forEach(GenericContainer::stop);
        NETWORK.close();
    }

    static String url(int i) {
        return "nats://" + SERVERS.get(i).getHost() + ":" + SERVERS.get(i).getMappedPort(4222);
    }

    /** Le cluster met quelques secondes à élire son responsable JetStream ; le controller réessaie de la même façon. */
    static void ensure(NatsMessaging m) throws Exception {
        long end = System.currentTimeMillis() + 60_000;
        while (true) {
            try {
                m.ensureInfrastructure("shared");
                m.ensureBucket("players", Duration.ofMinutes(1));
                return;
            } catch (Exception e) {
                if (System.currentTimeMillis() > end) {
                    throw e;
                }
                Thread.sleep(1000);
            }
        }
    }

    static List<Integer> replicas(Connection c) throws Exception {
        List<Integer> out = new ArrayList<>();
        out.add(c.jetStreamManagement().getStreamInfo(Subjects.eventStream("prod")).getConfiguration().getReplicas());
        for (String b : List.of("shared", "players")) {
            out.add(c.keyValueManagement().getStatus(Subjects.bucket("prod", b)).getConfiguration().getReplicas());
        }
        return out;
    }

    /** Sans responsable élu, NATS compte aussi le serveur d'origine parmi les copies à jour : attendre l'élection. */
    static boolean replicated(Connection c, String stream) throws Exception {
        var cluster = c.jetStreamManagement().getStreamInfo(stream).getClusterInfo();
        return cluster.getLeader() != null
                && cluster.getReplicas().stream().filter(r -> r.isCurrent() && r.getLag() == 0).count() == 2;
    }

    @Test
    void existingStreamsAreReplicatedAndSurviveTheLossOfAServer() throws Exception {
        try (Connection c = Nats.connect(url(0))) {
            NatsMessaging single = NatsMessaging.wrap(Identity.controller("prod"), c);
            ensure(single);
            assertThat(replicas(c)).containsExactly(1, 1, 1);
            single.keyValue("shared").put("k", "v".getBytes());

            ensure(NatsMessaging.wrap(Identity.controller("prod"), c).withReplicas(3));
            assertThat(replicas(c)).containsExactly(3, 3, 3);
            assertThat(c.keyValueManagement().getStatus(Subjects.bucket("prod", "players")).getConfiguration().getTtl())
                    .isEqualTo(Duration.ofMinutes(1));
            long end = System.currentTimeMillis() + 30_000;
            while (!replicated(c, "KV_" + Subjects.bucket("prod", "shared"))) {
                assertThat(System.currentTimeMillis()).isLessThan(end);
                Thread.sleep(200);
            }
        }
        SERVERS.get(0).stop();
        try (Connection c = Nats.connect(url(1))) {
            NatsMessaging m = NatsMessaging.wrap(Identity.controller("prod"), c).withReplicas(3);
            ensure(m);
            assertThat(new String(m.keyValue("shared").get("k").value)).isEqualTo("v");
        }
    }
}
