package io.ksmc.e2e;

import static io.ksmc.e2e.E2eSupport.CLIENT;
import static io.ksmc.e2e.E2eSupport.NAMESPACE;
import static io.ksmc.e2e.E2eSupport.await;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import io.fabric8.kubernetes.client.LocalPortForward;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/**
 * Lancé par scripts/e2e-multicluster.sh, contre le cluster principal : un joueur entre par le proxy du principal et arrive sur le
 * lobby du cluster membre (seul serveur du réseau). Ignoré hors de ce script.
 */
class MultiClusterE2eTest {
    private static final String PROXY = System.getenv("KSMC_MULTICLUSTER_PROXY");

    @Test
    void aPlayerJoinsAServerOfAnotherCluster() throws Exception {
        assumeTrue(PROXY != null, "seulement depuis scripts/e2e-multicluster.sh");
        try (LocalPortForward fwd = CLIENT.pods().inNamespace(NAMESPACE).withName(PROXY).portForward(25565);
                BotClient bot = BotClient.connect("127.0.0.1", fwd.getLocalPort(), "Voyageur")) {
            await("joueur en jeu", Duration.ofSeconds(60), () -> bot.disconnectReason() != null || bot.playing());
            assertThat(bot.disconnectReason()).isNull();
            assertThat(bot.playing()).isTrue();
        }
    }
}
