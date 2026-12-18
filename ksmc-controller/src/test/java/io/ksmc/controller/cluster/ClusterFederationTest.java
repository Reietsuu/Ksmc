package io.ksmc.controller.cluster;

import static org.assertj.core.api.Assertions.assertThat;

import io.ksmc.messaging.nats.NatsMessaging;
import io.ksmc.wire.messaging.Identity;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Base64;
import java.util.Optional;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;

class ClusterFederationTest {
    static GenericContainer<?> nats;
    static NatsMessaging primary;
    static NatsMessaging member;

    @BeforeAll
    static void start() throws Exception {
        nats = new GenericContainer<>("nats:2.11-alpine").withCommand("-js").withExposedPorts(4222);
        nats.start();
        String url = "nats://" + nats.getHost() + ":" + nats.getMappedPort(4222);
        primary = NatsMessaging.connect(Identity.controller("prod"), url, null, null);
        member = NatsMessaging.connect(Identity.controller("prod"), url, null, null);
    }

    @AfterAll
    static void stop() {
        primary.close();
        member.close();
        nats.stop();
    }

    /** Jeton de compte de service factice (seul l'émetteur est lu par le principal ; le membre fait la vraie vérification). */
    static String token(String issuer, String subject) {
        Base64.Encoder b64 = Base64.getUrlEncoder().withoutPadding();
        return b64.encodeToString("{\"alg\":\"RS256\"}".getBytes(StandardCharsets.UTF_8)) + "."
                + b64.encodeToString(("{\"iss\":\"" + issuer + "\",\"sub\":\"" + subject + "\"}").getBytes(StandardCharsets.UTF_8)) + ".sig";
    }

    @Test
    void thePrimaryAsksTheMemberThatIssuedTheToken() throws Exception {
        String good = token("https://member-b.example", "lobby-pod");
        ClusterFederation.serve(member, "prod", "eu-west", "https://member-b.example",
                t -> t.equals(good) ? Optional.of(Identity.service("prod", "lobby-3", "lobby", "server")) : Optional.empty(),
                Clock.systemUTC());
        var remote = ClusterFederation.remote(() -> primary, "prod");
        Optional<Identity> id = Optional.empty();
        for (int i = 0; i < 50 && id.isEmpty(); i++) { // annonce asynchrone
            id = remote.apply(good);
            Thread.sleep(100);
        }
        assertThat(id).hasValueSatisfying(i -> {
            assertThat(i.sender.name).isEqualTo("lobby-3");
            assertThat(i.task).isEqualTo("lobby");
            assertThat(i.environment).isEqualTo("server");
        });
        // jeton refusé par le membre ; émetteur d'aucun membre ; jeton illisible
        assertThat(remote.apply(token("https://member-b.example", "forged"))).isEmpty();
        assertThat(remote.apply(token("https://unknown.example", "x"))).isEmpty();
        assertThat(remote.apply("not-a-jwt")).isEmpty();
    }

    @Test
    void readsTheIssuerOfAServiceAccountToken() {
        assertThat(ClusterFederation.issuer(token("https://kubernetes.default.svc", "pod"))).isEqualTo("https://kubernetes.default.svc");
        assertThat(ClusterFederation.issuer("garbage")).isNull();
    }
}
