package io.ksmc.controller.backup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.fabric8.kubernetes.api.model.ObjectMetaBuilder;
import io.fabric8.kubernetes.api.model.PodBuilder;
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
import io.ksmc.controller.storage.FileArtifactStorage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@EnableKubernetesMockClient(crud = true)
class BackupTest {
    KubernetesClient client;
    @TempDir
    Path tmp;
    FileArtifactStorage storage;
    BackupManager manager;
    BackupScheduler scheduler;
    Instant now = Instant.parse("2026-12-14T02:50:00Z");
    final List<String> sent = new ArrayList<>();
    final List<Boolean> results = new ArrayList<>();
    String reply = "ok";
    final Clock clock = new Clock() {
        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    };

    @BeforeEach
    void setUp() throws Exception {
        storage = new FileArtifactStorage(tmp);
        restartController();
        ServiceTask task = new ServiceTask();
        task.setMetadata(new ObjectMetaBuilder().withName("survie").withNamespace("test").build());
        task.setSpec(new ServiceTaskSpec());
        task.getSpec().environment = Environment.SERVER;
        task.getSpec().software = new SoftwareRef();
        task.getSpec().staticServices = true;
        task.getSpec().backup = new ServiceTaskSpec.Backup();
        task.getSpec().backup.schedule = "0 3 * * *";
        task.getSpec().backup.keep = 2;
        task.getSpec().backup.excludes.add("dynmap/");
        client.resource(task).create();
        service("survie-1", CloudServiceStatus.Phase.Running);
    }

    void restartController() {
        EventRecorder events = new EventRecorder(client);
        manager = new BackupManager(client, storage, (service, command) -> {
            if (reply == null) {
                throw new IllegalStateException("messaging unavailable");
            }
            sent.add(service + " " + command);
            return reply;
        }, events, results::add, clock);
        scheduler = new BackupScheduler(client, "test", manager, events, clock);
    }

    void service(String name, CloudServiceStatus.Phase phase) {
        CloudService svc = new CloudService();
        svc.setMetadata(new ObjectMetaBuilder().withName(name).withNamespace("test").addToLabels(Ksmc.LABEL_TASK, "survie").build());
        svc.setSpec(new CloudServiceSpec());
        svc.getSpec().staticService = true;
        svc.getSpec().task = "survie";
        svc.setStatus(new CloudServiceStatus());
        svc.getStatus().phase = phase;
        client.resource(svc).createOr(r -> r.update());
    }

    CloudService service() {
        return client.resources(CloudService.class).inNamespace("test").withName("survie-1").get();
    }

    void at(String time) throws IOException {
        now = Instant.parse(time);
        scheduler.tick();
    }

    static InputStream in(String s) {
        return new ByteArrayInputStream(s.getBytes());
    }

    List<String> ids() throws IOException {
        return manager.list("test", "survie-1").stream().map(BackupManager.Info::id).toList();
    }

    List<String> events() {
        return client.v1().events().inNamespace("test").list().getItems().stream().map(e -> e.getReason()).toList();
    }

    @Test
    void scheduledBackupsRunOncePerOccurrenceAndAreRotated() throws Exception {
        at("2026-12-14T02:59:50Z");
        assertThat(sent).isEmpty();
        at("2026-12-14T03:00:10Z");
        at("2026-12-14T03:00:30Z");
        assertThat(sent).singleElement().asString().startsWith("survie-1 ksmc:backup {").contains("20261214-030010", "dynmap/");
        assertThat(manager.receive("test", "survie-1", "20261214-030010", in("a"))).isTrue();
        at("2026-12-14T03:00:50Z");
        assertThat(sent).hasSize(1);

        storage.write("backups/test/survie-1/20261201-000000-manual.zip", in("m"));
        for (String day : List.of("15", "16")) {
            at("2026-12-" + day + "T03:00:00Z");
            assertThat(manager.receive("test", "survie-1", "202612" + day + "-030000", in("b"))).isTrue();
        }
        // keep: 2 planifiées ; la manuelle, pourtant plus ancienne, reste.
        assertThat(ids()).containsExactly("20261216-030000", "20261215-030000", "20261201-000000-manual");
        assertThat(results).containsExactly(true, true, true);
        assertThat(events()).contains("BackupCompleted");
    }

    @Test
    void missedOccurrenceIsCaughtUpOnlyWithAnExistingHistory() throws Exception {
        at("2026-12-14T09:00:00Z");
        assertThat(sent).as("activer backup ne déclenche rien").isEmpty();

        storage.write("backups/test/survie-1/20261213-030000.zip", in("hier"));
        restartController();
        at("2026-12-14T09:10:00Z");
        assertThat(sent).hasSize(1);
    }

    @Test
    void stoppedServicesAreSkippedAndUnavailableOnesRetriedThenReported() throws Exception {
        at("2026-12-14T02:59:50Z");
        reply = null;
        at("2026-12-14T03:00:10Z");
        at("2026-12-14T03:10:00Z");
        assertThat(results).isEmpty();
        at("2026-12-14T03:15:10Z");
        assertThat(results).containsExactly(false);
        assertThat(events()).containsExactly("BackupFailed");

        CloudService svc = service();
        svc.getSpec().desiredState = CloudServiceSpec.DesiredState.Stopped;
        client.resource(svc).update();
        reply = "ok";
        at("2026-12-15T03:00:00Z");
        assertThat(sent).isEmpty();
        assertThat(results).hasSize(1);
    }

    @Test
    void atMostTwoScheduledBackupsRunTogether() throws Exception {
        service("survie-2", CloudServiceStatus.Phase.Running);
        service("survie-3", CloudServiceStatus.Phase.Running);
        at("2026-12-14T02:59:50Z");
        at("2026-12-14T03:00:00Z");
        assertThat(sent).hasSize(2);
        assertThat(manager.receive("test", "survie-1", "20261214-030000", in("a"))).isTrue();
        at("2026-12-14T03:00:20Z");
        assertThat(sent).hasSize(3);
        // Aucun envoi (ancien wrapper) : abandon après 5 minutes.
        at("2026-12-14T03:06:00Z");
        assertThat(results).containsExactly(true, false, false);
    }

    @Test
    void invalidScheduleIsReportedOnce() throws Exception {
        client.resources(ServiceTask.class).inNamespace("test").withName("survie").edit(t -> {
            t.getSpec().backup.schedule = "tous les jours";
            return t;
        });
        at("2026-12-14T03:00:00Z");
        at("2026-12-14T03:00:20Z");
        assertThat(events()).containsExactly("BackupScheduleInvalid");
    }

    @Test
    void onlyTheRequestedArchiveIsAcceptedOnce() throws Exception {
        assertThat(manager.receive("test", "survie-1", "20261214-030000", in("x"))).isFalse();
        String id = manager.request(service(), true);
        assertThat(id).isEqualTo("20261214-025000-manual");
        assertThatThrownBy(() -> manager.request(service(), true)).hasMessageContaining("déjà en cours");
        assertThat(manager.receive("test", "survie-2", id, in("x"))).isFalse();
        assertThat(manager.receive("test", "survie-1", id, in("bon"))).isTrue();
        assertThat(manager.receive("test", "survie-1", id, in("écrasé"))).isFalse();
        assertThat(new String(manager.open("test", "survie-1", id).orElseThrow().readAllBytes())).isEqualTo("bon");
    }

    @Test
    void interruptedUploadStoresNothing() throws Exception {
        String id = manager.request(service(), true);
        InputStream cut = new InputStream() {
            int n;

            @Override
            public int read() throws IOException {
                if (n++ > 10) {
                    throw new IOException("early EOF");
                }
                return 'x';
            }
        };
        assertThatThrownBy(() -> manager.receive("test", "survie-1", id, cut)).isInstanceOf(IOException.class);
        manager.failed("test", "survie-1", id, "signalé aussi par le wrapper");
        assertThat(ids()).isEmpty();
        assertThat(results).containsExactly(false);
        assertThat(events()).containsExactly("BackupFailed");
    }

    @Test
    void restoreMarksTheServiceRestartsItAndProtectsTheArchive() throws Exception {
        storage.write("backups/test/survie-1/20261201-030000.zip", in("a"));
        client.resource(new PodBuilder().withNewMetadata().withName("survie-1").withNamespace("test").endMetadata().build()).create();
        assertThat(manager.restoreFor(service())).isNull();
        assertThatThrownBy(() -> manager.restore(service(), "20261202-030000")).hasMessageContaining("introuvable");

        manager.restore(service(), "20261201-030000");

        assertThat(client.pods().inNamespace("test").withName("survie-1").get()).isNull();
        var restore = manager.restoreFor(service());
        assertThat(restore.request).startsWith("20261201-030000@");
        assertThat(restore.url).isEqualTo("/internal/v1/services/test/survie-1/restore");
        assertThat(restore.excludes).containsExactly("dynmap/");
        assertThatThrownBy(() -> manager.delete("test", "survie-1", "20261201-030000")).hasMessageContaining("en attente");

        manager.restored("test", "survie-1", "autre demande");
        assertThat(manager.restoringId("test", "survie-1")).isEqualTo("20261201-030000");
        manager.restored("test", "survie-1", restore.request);
        assertThat(manager.restoringId("test", "survie-1")).isNull();
        manager.delete("test", "survie-1", "20261201-030000");
        assertThat(ids()).isEmpty();
    }

    @Test
    void dynamicServicesAndUnsafeNamesAreRefused() throws Exception {
        CloudService svc = service();
        svc.getSpec().staticService = false;
        assertThatThrownBy(() -> manager.request(svc, true)).hasMessageContaining("statique");
        assertThatThrownBy(() -> manager.list("test", "..")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> manager.open("test", "survie-1", "../x")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void failedCopiesAreReportedOnceUntilTheySucceed() {
        String key = "backups/test/survie-1/20261201-030000.zip";
        manager.copied(key, "panne");
        manager.copied(key, "panne");
        assertThat(copyEvents()).containsExactly("BackupCopyFailed");
        manager.copied(key, null);
        manager.copied(key, null);
        assertThat(copyEvents()).containsExactlyInAnyOrder("BackupCopyFailed", "BackupCopied");
        manager.copied("backups/test/supprime-1/20261201-030000.zip", "panne"); // service supprimé
        assertThat(copyEvents()).hasSize(2);
    }

    private List<String> copyEvents() {
        return client.v1().events().inAnyNamespace().list().getItems().stream().map(e -> e.getReason())
                .filter(r -> r.startsWith("BackupCop")).toList();
    }
}
