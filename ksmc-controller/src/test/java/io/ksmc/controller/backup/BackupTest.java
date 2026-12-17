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
import java.util.Map;
import java.util.TreeMap;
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

    /** Archive ZIP ; arguments : chemin, contenu, chemin, contenu... */
    static byte[] zip(String... files) throws IOException {
        var out = new java.io.ByteArrayOutputStream();
        try (var zip = new java.util.zip.ZipOutputStream(out)) {
            for (int i = 0; i < files.length; i += 2) {
                zip.putNextEntry(new java.util.zip.ZipEntry(files[i]));
                zip.write(files[i + 1].getBytes());
                zip.closeEntry();
            }
        }
        return out.toByteArray();
    }

    static Map<String, String> unzip(InputStream in) throws IOException {
        Map<String, String> out = new TreeMap<>();
        try (var zip = new java.util.zip.ZipInputStream(in)) {
            for (java.util.zip.ZipEntry e; (e = zip.getNextEntry()) != null;) {
                out.put(e.getName(), new String(zip.readAllBytes()));
            }
        }
        return out;
    }

    /** Sauvegarde planifiée du jour ; attend les empreintes si elle est complète. */
    void backup(int day, String... files) throws Exception {
        at("2026-12-%02dT03:00:00Z".formatted(day));
        String id = "202612%02d-030000".formatted(day);
        assertThat(manager.receive("test", "survie-1", id, new ByteArrayInputStream(zip(files)))).isTrue();
        if (storage.exists("backups/test/survie-1/" + id + ".zip")) {
            for (int i = 0; i < 200 && !storage.exists("backups/test/survie-1/" + id + ".sums.json"); i++) {
                Thread.sleep(20);
            }
        }
    }

    void incremental(int fullEvery, int keep) throws Exception {
        client.resources(ServiceTask.class).inNamespace("test").withName("survie").edit(t -> {
            t.getSpec().backup.fullEvery = fullEvery;
            t.getSpec().backup.keep = keep;
            return t;
        });
        at("2026-12-01T02:59:00Z");
    }

    List<String> files() throws IOException {
        return storage.list("backups/test/survie-1/").stream().map(k -> k.substring(k.lastIndexOf('/') + 1)).toList();
    }

    @Test
    void incrementalBackupsStoreOnlyChangesAndGiveBackEverything() throws Exception {
        incremental(3, 7);
        backup(1, "world/a.mca", "a1", "world/b.mca", "b1", "ops.json", "[]");
        backup(2, "world/a.mca", "a2", "world/b.mca", "b1", "new.txt", "n");
        backup(3, "world/a.mca", "a1", "world/b.mca", "b1", "ops.json", "[]");
        backup(4, "world/a.mca", "a4");
        assertThat(files()).containsExactlyInAnyOrder("20261201-030000.zip", "20261201-030000.sums.json",
                "20261202-030000.1-20261201-030000.zip", "20261203-030000.2-20261201-030000.zip",
                "20261204-030000.zip", "20261204-030000.sums.json");
        assertThat(unzip(storage.open("backups/test/survie-1/20261202-030000.1-20261201-030000.zip").orElseThrow()))
                .containsOnlyKeys("world/a.mca", "new.txt", IncrementalArchives.INDEX);

        // ops.json, supprimé avant la deuxième, n'y revient pas
        assertThat(unzip(manager.open("test", "survie-1", "20261202-030000").orElseThrow()))
                .isEqualTo(Map.of("world/a.mca", "a2", "world/b.mca", "b1", "new.txt", "n"));
        assertThat(unzip(manager.open("test", "survie-1", "20261203-030000").orElseThrow()))
                .isEqualTo(Map.of("world/a.mca", "a1", "world/b.mca", "b1", "ops.json", "[]"));
        assertThat(manager.size("test", "survie-1", "20261202-030000")).isEqualTo(-1);
        assertThat(manager.list("test", "survie-1")).extracting(BackupManager.Info::base)
                .containsExactly(null, "20261201-030000", "20261201-030000", null);

        now = Instant.parse("2026-12-04T10:00:00Z");
        String manual = manager.request(service(), true);
        assertThat(manager.receive("test", "survie-1", manual, new ByteArrayInputStream(zip("world/a.mca", "a4")))).isTrue();
        assertThat(files()).contains(manual + ".zip").doesNotContain(manual + ".sums.json");
    }

    @Test
    void aFullBackupIsKeptWhileAnIncrementalNeedsIt() throws Exception {
        incremental(3, 2);
        for (int day = 1; day <= 4; day++) {
            backup(day, "a", "v" + day, "b", "fixe");
        }
        // keep: 2 (jours 3 et 4) ; la complète du jour 1 sert encore au jour 3
        assertThat(ids()).containsExactly("20261204-030000", "20261203-030000", "20261201-030000");
        assertThatThrownBy(() -> manager.delete("test", "survie-1", "20261201-030000")).hasMessageContaining("20261203-030000");
        backup(5, "a", "v5", "b", "fixe");
        assertThat(files()).containsExactlyInAnyOrder("20261204-030000.zip", "20261204-030000.sums.json",
                "20261205-030000.1-20261204-030000.zip");
        manager.delete("test", "survie-1", "20261205-030000");
        manager.delete("test", "survie-1", "20261204-030000");
        assertThat(files()).isEmpty();
    }

    @Test
    void damagedOrMissingArchivesFailInsteadOfGivingPartialFiles() throws Exception {
        incremental(7, 7);
        backup(1, "a", "v1", "b", "fixe");
        backup(2, "a", "v2", "b", "fixe");
        storage.delete("backups/test/survie-1/20261201-030000.zip");
        InputStream in = manager.open("test", "survie-1", "20261202-030000").orElseThrow();
        assertThatThrownBy(in::readAllBytes).isInstanceOf(IOException.class).hasMessageContaining("missing");
        backup(3, "a", "v3", "b", "fixe");
        assertThat(files()).contains("20261203-030000.zip");

        // envoi coupé au milieu d'une incrémentale
        at("2026-12-04T03:00:00Z");
        byte[] whole = zip("a", "v4", "b", "fixe", "c", "x".repeat(5000));
        InputStream cut = new java.io.SequenceInputStream(new ByteArrayInputStream(whole, 0, whole.length / 2), new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("early EOF");
            }
        });
        assertThatThrownBy(() -> manager.receive("test", "survie-1", "20261204-030000", cut)).isInstanceOf(IOException.class);
        assertThat(ids()).doesNotContain("20261204-030000");
        assertThat(results).endsWith(false);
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
