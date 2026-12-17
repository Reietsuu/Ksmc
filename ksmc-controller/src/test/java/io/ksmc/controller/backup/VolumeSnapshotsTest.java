package io.ksmc.controller.backup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import io.fabric8.kubernetes.api.model.ObjectMetaBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.server.mock.EnableKubernetesMockClient;
import io.ksmc.api.model.CloudService;
import io.ksmc.api.model.CloudServiceSpec;
import io.ksmc.api.model.CloudServiceStatus;
import io.ksmc.api.model.Environment;
import io.ksmc.api.model.Ksmc;
import io.ksmc.api.model.ServiceTask;
import io.ksmc.api.model.ServiceTaskSpec;
import io.ksmc.api.model.SoftwareRef;
import io.ksmc.controller.reconciler.EventRecorder;
import io.ksmc.wire.manifest.BackupRequest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

@EnableKubernetesMockClient(crud = true)
class VolumeSnapshotsTest {
    KubernetesClient client;
    final List<String> sent = new CopyOnWriteArrayList<>();
    int notReadyAnswers = 1;
    VolumeSnapshots snapshots;

    @BeforeEach
    void setUp() {
        snapshots = new VolumeSnapshots(client, (service, command) -> {
            sent.add(command);
            if (command.equals(BackupRequest.FREEZE_READY) && notReadyAnswers-- > 0) {
                return "error: writes are not suspended yet";
            }
            return "ok";
        }, new EventRecorder(client), Clock.fixed(Instant.parse("2026-12-17T03:00:00Z"), ZoneOffset.UTC));
        snapshots.poll = Duration.ofMillis(20);
        snapshots.cutTimeout = Duration.ofSeconds(5);
        ServiceTask task = new ServiceTask();
        task.setMetadata(new ObjectMetaBuilder().withName("survie").withNamespace("test").build());
        task.setSpec(new ServiceTaskSpec());
        task.getSpec().environment = Environment.SERVER;
        task.getSpec().software = new SoftwareRef();
        task.getSpec().staticServices = true;
        task.getSpec().backup = new ServiceTaskSpec.Backup();
        task.getSpec().backup.schedule = "0 3 * * *";
        task.getSpec().backup.volumeSnapshots = new ServiceTaskSpec.VolumeSnapshots();
        task.getSpec().backup.volumeSnapshots.className = "csi-snap";
        client.resource(task).create();
    }

    CloudService service(CloudServiceStatus.Phase phase) {
        CloudService svc = new CloudService();
        svc.setMetadata(new ObjectMetaBuilder().withName("survie-1").withNamespace("test").build());
        svc.setSpec(new CloudServiceSpec());
        svc.getSpec().staticService = true;
        svc.getSpec().task = "survie";
        svc.setStatus(new CloudServiceStatus());
        svc.getStatus().phase = phase;
        return client.resource(svc).createOr(r -> r.update());
    }

    /** Joue le rôle du contrôleur de snapshots CSI : le snapshot est pris, puis prêt. */
    Thread storage(AtomicBoolean stop) {
        return Thread.ofVirtual().start(() -> {
            while (!stop.get()) {
                for (GenericKubernetesResource r : client.genericKubernetesResources(VolumeSnapshots.CONTEXT).inNamespace("test").list().getItems()) {
                    if (r.getAdditionalProperties().get("status") == null) {
                        r.setAdditionalProperty("status", Map.of("creationTime", "2026-12-17T03:00:01Z", "readyToUse", true, "restoreSize", "3Gi"));
                        client.genericKubernetesResources(VolumeSnapshots.CONTEXT).inNamespace("test").resource(r).update();
                    }
                }
                try {
                    Thread.sleep(10);
                } catch (InterruptedException e) {
                    return;
                }
            }
        });
    }

    @Test
    void aRunningServiceSuspendsWritesWhileTheStorageTakesTheSnapshot() throws Exception {
        AtomicBoolean stop = new AtomicBoolean();
        Thread csi = storage(stop);
        try {
            String name = snapshots.take(service(CloudServiceStatus.Phase.Running), false);
            assertThat(name).isEqualTo("survie-1-20261217-030000");
            assertThat(sent).containsExactly(BackupRequest.FREEZE + "180", BackupRequest.FREEZE_READY, BackupRequest.FREEZE_READY,
                    BackupRequest.THAW);
            GenericKubernetesResource r = client.genericKubernetesResources(VolumeSnapshots.CONTEXT).inNamespace("test").withName(name).get();
            assertThat(r.getMetadata().getLabels()).containsEntry(Ksmc.LABEL_SERVICE, "survie-1").containsEntry(Ksmc.LABEL_TASK, "survie")
                    .containsEntry(Ksmc.LABEL_SNAPSHOT_TYPE, "scheduled");
            assertThat(r.getAdditionalProperties().get("spec").toString()).contains("volumeSnapshotClassName=csi-snap", "persistentVolumeClaimName=");

            sent.clear();
            String manual = snapshots.take(service(CloudServiceStatus.Phase.Stopped), true);
            assertThat(sent).as("service arrêté : rien à suspendre").isEmpty();
            assertThat(manual).endsWith("-m");
        } finally {
            stop.set(true);
            csi.join();
        }
    }

    @Test
    void retentionKeepsManualSnapshotsAndRestoreNeedsAReadySnapshot() throws Exception {
        CloudService svc = service(CloudServiceStatus.Phase.Stopped);
        for (String n : List.of("survie-1-20261215-030000", "survie-1-20261216-030000", "survie-1-20261217-030000", "survie-1-20261214-120000-m")) {
            GenericKubernetesResource r = new GenericKubernetesResource();
            r.setApiVersion("snapshot.storage.k8s.io/v1");
            r.setKind("VolumeSnapshot");
            r.setMetadata(new ObjectMetaBuilder().withName(n).withNamespace("test").addToLabels(Ksmc.LABEL_SERVICE, "survie-1")
                    .addToLabels(Ksmc.LABEL_SNAPSHOT_TYPE, n.endsWith("-m") ? "manual" : "scheduled").build());
            r.setAdditionalProperty("status", Map.of("readyToUse", !n.contains("20261217")));
            client.genericKubernetesResources(VolumeSnapshots.CONTEXT).inNamespace("test").resource(r).create();
        }
        snapshots.expire(svc, 2);
        assertThat(snapshots.list("test", "survie-1")).extracting(VolumeSnapshots.Info::name)
                .containsExactly("survie-1-20261217-030000", "survie-1-20261216-030000", "survie-1-20261214-120000-m");

        assertThatThrownBy(() -> snapshots.restore(svc, "survie-1-20261217-030000")).hasMessageContaining("not ready");
        assertThatThrownBy(() -> snapshots.restore(svc, "other-1-20261217-030000")).hasMessageContaining("not found");
        snapshots.restore(svc, "survie-1-20261216-030000");
        assertThat(client.resources(CloudService.class).inNamespace("test").withName("survie-1").get().getMetadata().getAnnotations())
                .containsEntry(Ksmc.ANNOTATION_RESTORE_SNAPSHOT, "survie-1-20261216-030000@" + Instant.parse("2026-12-17T03:00:00Z").toEpochMilli());
    }
}
