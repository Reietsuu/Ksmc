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
}
