package io.ksmc.controller.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import io.fabric8.kubernetes.api.model.ObjectMetaBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.server.mock.EnableKubernetesMockClient;
import io.ksmc.api.model.CloudService;
import io.ksmc.api.model.CloudServiceSpec;
import io.ksmc.wire.bridge.ServiceReport;
import io.ksmc.wire.messaging.CloudEvent;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

@EnableKubernetesMockClient(crud = true)
class BridgeHubTest {
    KubernetesClient client;

    @Test
    void frozenReportPublishesOneEventAndCountsIt() {
        CloudService svc = new CloudService();
        svc.setMetadata(new ObjectMetaBuilder().withName("proxy-1").withNamespace("prod").build());
        svc.setSpec(new CloudServiceSpec());
        svc.getSpec().task = "proxy";
        client.resource(svc).create();
        List<CloudEvent> events = new ArrayList<>();
        List<String> frozenTasks = new ArrayList<>();
        BridgeHub hub = new BridgeHub(client, "prod", events::add, Clock.systemUTC());
        hub.onFrozen(frozenTasks::add);

        ServiceReport r = new ServiceReport();
        r.service = "proxy-1";
        hub.onReport(r);
        ServiceReport frozen = new ServiceReport();
        frozen.service = "proxy-1";
        frozen.frozen = "bus d'événements sans réponse depuis 31 s";
        hub.onReport(frozen);
        hub.onReport(frozen);

        assertThat(events).extracting(e -> e.type).containsExactly("service.frozen");
        assertThat(events.get(0).subject).isEqualTo("proxy-1");
        assertThat(events.get(0).data.getAsJsonObject().get("reason").getAsString()).contains("31 s");
        assertThat(frozenTasks).containsExactly("proxy");
    }

    @Test
    void heapAndGcReachTheServiceStatus() {
        CloudService svc = new CloudService();
        svc.setMetadata(new ObjectMetaBuilder().withName("lobby-1").withNamespace("prod").build());
        svc.setSpec(new CloudServiceSpec());
        svc.getSpec().task = "lobby";
        client.resource(svc).create();
        BridgeHub hub = new BridgeHub(client, "prod", e -> { }, Clock.systemUTC());

        ServiceReport r = new ServiceReport();
        r.service = "lobby-1";
        r.heapUsedBytes = 300L << 20;
        r.heapMaxBytes = 1024L << 20;
        r.gcCount = 42L;
        r.gcTimeMillis = 900L;
        hub.onReport(r);

        io.ksmc.api.model.CloudServiceStatus st = client.resources(CloudService.class).inNamespace("prod")
                .withName("lobby-1").get().getStatus();
        assertThat(st).isNotNull();
        assertThat(st.heapUsedBytes).isEqualTo(300L << 20);
        assertThat(st.heapMaxBytes).isEqualTo(1024L << 20);
        assertThat(st.gcCount).isEqualTo(42L);
        assertThat(st.gcTimeMillis).isEqualTo(900L);

        io.ksmc.api.model.CloudServiceStatus overlaid = new io.ksmc.api.model.CloudServiceStatus();
        hub.overlay("lobby-1", overlaid);
        assertThat(overlaid.heapUsedBytes).isEqualTo(300L << 20);
        assertThat(overlaid.gcTimeMillis).isEqualTo(900L);
    }

    @Test
    void oneSlowServiceDoesNotDelayTheOthersAndItsLastReportWins() throws Exception {
        for (String name : List.of("slow-1", "lobby-1")) {
            CloudService svc = new CloudService();
            svc.setMetadata(new ObjectMetaBuilder().withName(name).withNamespace("prod").build());
            svc.setSpec(new CloudServiceSpec());
            svc.getSpec().task = name;
            client.resource(svc).create();
        }
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        List<String> frozen = new java.util.concurrent.CopyOnWriteArrayList<>();
        BridgeHub hub = new BridgeHub(client, "prod", e -> { }, Clock.systemUTC());
        hub.onFrozen(task -> {
            frozen.add(task);
            try {
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        hub.enqueue(report("slow-1", 1, "gelé"));
        await(() -> !frozen.isEmpty());
        hub.enqueue(report("slow-1", 2, null));
        hub.enqueue(report("slow-1", 3, null));
        hub.enqueue(report("lobby-1", 7, null));
        await(() -> hub.report("lobby-1") != null && hub.report("lobby-1").onlinePlayers == 7);
        assertThat(hub.report("slow-1").onlinePlayers).isEqualTo(1);
        release.countDown();
        await(() -> hub.report("slow-1").onlinePlayers == 3);
        assertThat(frozen).containsExactly("slow-1");
    }

    private static ServiceReport report(String service, int players, String frozen) {
        ServiceReport r = new ServiceReport();
        r.service = service;
        r.onlinePlayers = players;
        r.frozen = frozen;
        return r;
    }

    private static void await(java.util.function.BooleanSupplier condition) throws InterruptedException {
        long limit = System.nanoTime() + 10_000_000_000L;
        while (!condition.getAsBoolean()) {
            assertThat(System.nanoTime()).as("délai").isLessThan(limit);
            Thread.sleep(10);
        }
    }
}
