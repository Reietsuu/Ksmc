package io.ksmc.controller.reconciler;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientException;
import io.fabric8.kubernetes.client.server.mock.EnableKubernetesMockClient;
import io.fabric8.kubernetes.client.utils.Serialization;
import io.javaoperatorsdk.operator.Operator;
import io.javaoperatorsdk.operator.api.reconciler.Context;
import io.javaoperatorsdk.operator.api.reconciler.ErrorStatusUpdateControl;
import io.javaoperatorsdk.operator.api.reconciler.Reconciler;
import io.javaoperatorsdk.operator.api.reconciler.UpdateControl;
import io.ksmc.api.model.CloudService;
import io.ksmc.api.model.KsmcStatus;
import io.ksmc.api.model.ServiceGroup;
import io.ksmc.controller.bridge.BridgeHub;
import io.ksmc.wire.messaging.CloudEvent;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

@EnableKubernetesMockClient(crud = true)
class ServiceDeletionTest {
    KubernetesClient client;
    final List<CloudEvent> published = new CopyOnWriteArrayList<>();

    CloudService create(String name) {
        return client.resource(Serialization.unmarshal("""
                apiVersion: ksmc.io/v1alpha1
                kind: CloudService
                metadata: {name: %s, namespace: test}
                spec: {environment: server, software: {name: paper}, task: lobby}
                """.formatted(name), CloudService.class)).create();
    }

    static void await(BooleanSupplier condition) throws InterruptedException {
        for (int i = 0; i < 100 && !condition.getAsBoolean(); i++) {
            Thread.sleep(50);
        }
        assertThat(condition.getAsBoolean()).isTrue();
    }

    @Test
    void anyDeletionIsPublishedEvenWhenTheNameIsReusedAtOnce() throws Exception {
        create("lobby-1");
        BridgeHub bridges = new BridgeHub(client, "test", published::add, Clock.systemUTC());
        try (ServiceDeletionWatcher watcher = new ServiceDeletionWatcher(published::add, bridges).start(client, "test")) {
            client.resources(CloudService.class).inNamespace("test").withName("lobby-1").delete();
            create("lobby-1");
            await(() -> !published.isEmpty());
            client.resources(CloudService.class).inNamespace("test").withName("lobby-1").delete();
            await(() -> published.size() == 2);
        }
        assertThat(published).extracting(e -> e.type).containsOnly("service.deleted");
        assertThat(published).extracting(e -> e.subject).containsOnly("lobby-1");
        assertThat(published.getFirst().task).isEqualTo("lobby");
    }

    /** Reconciler dont la ressource disparaît avant le patch du statut. */
    static class Vanishing implements Reconciler<ServiceGroup> {
        final AtomicInteger runs = new AtomicInteger();

        @Override
        public UpdateControl<ServiceGroup> reconcile(ServiceGroup group, Context<ServiceGroup> context) {
            runs.incrementAndGet();
            context.getClient().resource(group).delete();
            group.setStatus(new KsmcStatus());
            group.getStatus().observedGeneration = 1L;
            return UpdateControl.patchStatus(group);
        }

        @Override
        public ErrorStatusUpdateControl<ServiceGroup> updateErrorStatus(ServiceGroup group, Context<ServiceGroup> context,
                Exception e) {
            return DeletedPrimary.handle(context.getClient(), group, e);
        }
    }

    @Test
    void statusPatchOfADeletedResourceIsSilent() throws Exception {
        Logger sdk = (Logger) LoggerFactory.getLogger("io.javaoperatorsdk.operator.processing.event");
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        sdk.addAppender(logs);
        Vanishing reconciler = new Vanishing();
        Operator operator = new Operator(o -> o.withKubernetesClient(client).withUseSSAToPatchPrimaryResource(false)
                .withCloseClientOnStop(false).checkingCRDAndValidateLocalModel(false));
        operator.register(reconciler, o -> o.settingNamespace("test"));
        operator.start();
        try {
            client.resource(Serialization.unmarshal("""
                    apiVersion: ksmc.io/v1alpha1
                    kind: ServiceGroup
                    metadata: {name: g, namespace: test}
                    spec: {}
                    """, ServiceGroup.class)).create();
            await(() -> reconciler.runs.get() > 0);
            Thread.sleep(Duration.ofSeconds(3));
        } finally {
            operator.stop();
            sdk.detachAppender(logs);
        }
        assertThat(reconciler.runs).hasValue(1);
        assertThat(logs.list).filteredOn(e -> e.getLevel().isGreaterOrEqual(Level.WARN)).isEmpty();
    }

    @Test
    void otherErrorsKeepTheDefaultProcessing() {
        CloudService svc = create("lobby-2");
        Exception notFound = new KubernetesClientException("not found", 404, null);
        assertThat(DeletedPrimary.handle(client, svc, notFound).isDefaultErrorProcessing()).isTrue();
        client.resource(svc).delete();
        assertThat(DeletedPrimary.handle(client, svc, notFound).isNoRetry()).isTrue();
        assertThat(DeletedPrimary.handle(client, svc, new KubernetesClientException("boom", 500, null))
                .isDefaultErrorProcessing()).isTrue();
    }
}
