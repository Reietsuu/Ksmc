package io.ksmc.controller.leader;

import static org.assertj.core.api.Assertions.assertThat;

import io.fabric8.kubernetes.api.model.PodBuilder;
import io.fabric8.kubernetes.api.model.coordination.v1.Lease;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.server.mock.EnableKubernetesMockClient;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

@EnableKubernetesMockClient(crud = true)
class LeadershipTest {
    /** Verrou long : seule une libération explicite permet de le reprendre pendant le test. */
    static final Leadership.Timing LONG =
            new Leadership.Timing(Duration.ofSeconds(60), Duration.ofSeconds(50), Duration.ofMillis(100));
    static final Leadership.Timing SHORT =
            new Leadership.Timing(Duration.ofSeconds(3), Duration.ofSeconds(1), Duration.ofMillis(100));

    KubernetesClient client;
    final List<Leadership> open = new ArrayList<>();

    @BeforeEach
    void pods() {
        for (String name : List.of("ksmc-a", "ksmc-b")) {
            client.resource(new PodBuilder().withNewMetadata().withName(name).withNamespace("test")
                    .addToLabels("app", "ksmc").endMetadata().build()).create();
        }
    }

    @AfterEach
    void close() {
        open.forEach(Leadership::close);
    }

    Leadership start(String pod, Runnable onLost, Leadership.Timing timing) {
        Leadership l = new Leadership(client, "test", pod, onLost, timing).start();
        open.add(l);
        return l;
    }

    static CompletableFuture<Void> elected(Leadership l) {
        return CompletableFuture.runAsync(l::await);
    }

    static void await(java.util.function.BooleanSupplier cond) throws InterruptedException {
        long end = System.currentTimeMillis() + 15_000;
        while (!cond.getAsBoolean()) {
            assertThat(System.currentTimeMillis()).as("délai").isLessThan(end);
            Thread.sleep(50);
        }
    }

    List<String> leaders() {
        return client.pods().inNamespace("test").withLabel("ksmc.io/leader", "true").list().getItems().stream()
                .map(p -> p.getMetadata().getName()).toList();
    }

    @Test
    void standbyTakesOverWhenTheLeaderReleasesItsLock() throws Exception {
        AtomicInteger lost = new AtomicInteger();
        Leadership a = start("ksmc-a", lost::incrementAndGet, LONG);
        elected(a).get(10, TimeUnit.SECONDS);
        a.publish();
        assertThat(a.hasOtherLeader()).isFalse();

        Leadership b = start("ksmc-b", lost::incrementAndGet, LONG);
        CompletableFuture<Void> bElected = elected(b);
        await(b::hasOtherLeader);
        assertThat(bElected).isNotDone();
        assertThat(leaders()).containsExactly("ksmc-a");

        a.close();
        bElected.get(10, TimeUnit.SECONDS);
        // Le Service ne change de cible qu'une fois le nouveau controller prêt.
        assertThat(leaders()).containsExactly("ksmc-a");
        b.publish();
        assertThat(leaders()).containsExactly("ksmc-b");
        assertThat(lost).as("un arrêt normal n'est pas une perte").hasValue(0);
    }

    @Test
    void leaderStopsWhenAnotherOneHoldsTheLock() throws Exception {
        AtomicBoolean lost = new AtomicBoolean();
        elected(start("ksmc-a", () -> lost.set(true), SHORT)).get(10, TimeUnit.SECONDS);

        // Verrou pris par un autre sans que l'actif l'ait rendu (ex. après une longue coupure).
        await(() -> {
            try {
                client.resources(Lease.class).inNamespace("test").withName(Leadership.LEASE).edit(l -> {
                    l.getSpec().setHolderIdentity("ksmc-b");
                    l.getSpec().setLeaseDurationSeconds(60);
                    return l;
                });
            } catch (RuntimeException conflict) {
                return false;
            }
            return true;
        });

        await(lost::get);
    }

    @Test
    void restartedContainerLosesItsLabelUntilItIsReadyAgain() throws Exception {
        Leadership first = start("ksmc-a", () -> { }, LONG);
        elected(first).get(10, TimeUnit.SECONDS);
        first.publish();

        // Même Pod, nouveau processus : le verrou est à lui, sans attente.
        Leadership second = start("ksmc-a", () -> { }, LONG);
        assertThat(leaders()).isEmpty();
        elected(second).get(5, TimeUnit.SECONDS);
        second.publish();
        assertThat(leaders()).containsExactly("ksmc-a");
    }

    @Test
    void standbyIsReadyOnlyWhenAnotherControllerLeads() throws Exception {
        AtomicBoolean other = new AtomicBoolean();
        try (StandbyServer s = new StandbyServer(0, other::get)) {
            assertThat(status(s, "/healthz")).isEqualTo(200);
            assertThat(status(s, "/readyz")).isEqualTo(503);
            other.set(true);
            assertThat(status(s, "/readyz")).isEqualTo(200);
            assertThat(status(s, "/api/v1/tasks")).isEqualTo(503);
        }
    }

    static int status(StandbyServer s, String path) throws Exception {
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + s.port() + path)).build(),
                HttpResponse.BodyHandlers.discarding()).statusCode();
    }
}
