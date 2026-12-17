package io.ksmc.controller.backup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.fabric8.kubernetes.api.model.ObjectMetaBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.server.mock.EnableKubernetesMockClient;
import io.ksmc.api.model.Environment;
import io.ksmc.api.model.KsmcModule;
import io.ksmc.api.model.KsmcModuleSpec;
import io.ksmc.api.model.ServiceTask;
import io.ksmc.api.model.ServiceTaskSpec;
import io.ksmc.api.model.SoftwareRef;
import io.ksmc.controller.storage.FileArtifactStorage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@EnableKubernetesMockClient(crud = true)
class NetworkBackupsTest {
    KubernetesClient client;
    @TempDir
    Path data;
    NetworkBackups backups;
    Instant now = Instant.parse("2026-12-16T03:50:00Z");
    final List<Boolean> results = new ArrayList<>();
    int restarts;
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
    void setUp() throws IOException {
        backups = new NetworkBackups(client, "test", new FileArtifactStorage(data), data, results::add, () -> restarts++, Runnable::run,
                clock);
        file("templates/lobby/default/server.properties", "motd=avant");
        file("module-data/permissions/groups.json", "avant");
        file("module-data/permissions/groups.json.tmp", "écriture en cours");
        file("artifacts/paper.jar", "se retélécharge");
        task("lobby", 1024, "kubectl");
    }

    private void file(String path, String content) throws IOException {
        Files.createDirectories(data.resolve(path).getParent());
        Files.writeString(data.resolve(path), content);
    }

    private void task(String name, int memory, String managedBy) {
        ServiceTask t = new ServiceTask();
        t.setMetadata(new ObjectMetaBuilder().withName(name).withNamespace("test").addToLabels("app.kubernetes.io/managed-by", managedBy)
                .addToAnnotations("note", "gardée").build());
        t.setSpec(new ServiceTaskSpec());
        t.getSpec().environment = Environment.SERVER;
        t.getSpec().software = new SoftwareRef();
        t.getSpec().memoryMb = memory;
        client.resource(t).createOr(r -> r.update());
    }

    private ServiceTask task(String name) {
        return client.resources(ServiceTask.class).inNamespace("test").withName(name).get();
    }

    private String backup() throws Exception {
        String id = backups.create(true, 0);
        now = now.plusSeconds(5);
        assertThat(backups.operation().error()).isNull();
        return id;
    }

    @Test
    void restoreBringsBackFilesAndResources() throws Exception {
        String id = backup();
        assertThat(results).containsExactly(true);

        file("templates/lobby/default/server.properties", "motd=après");
        file("templates/ajoute.txt", "x");
        Files.delete(data.resolve("module-data/permissions/groups.json"));
        task("lobby", 4096, "kubectl");
        backups.restore(id);
        assertThat(restarts).isEqualTo(1);
        assertThat(data.resolve("templates/lobby/default/server.properties")).as("rien avant le redémarrage").hasContent("motd=après");
        assertThat(backups.list()).as("l'état remplacé est sauvegardé").hasSize(2);

        NetworkBackups.applyPending(client, "test", data);
        assertThat(data.resolve("templates/lobby/default/server.properties")).hasContent("motd=avant");
        assertThat(data.resolve("templates/ajoute.txt")).doesNotExist();
        assertThat(data.resolve("module-data/permissions/groups.json")).hasContent("avant");
        assertThat(data.resolve("module-data/permissions/groups.json.tmp")).doesNotExist();
        assertThat(data.resolve("artifacts/paper.jar")).exists();
        assertThat(data.resolve("restore-ready")).doesNotExist();
        assertThat(task("lobby").getSpec().memoryMb).isEqualTo(1024);
        NetworkBackups.applyPending(client, "test", data); // sans restauration prête : rien
    }

    /** Stockage S3 simulé : un autre dossier, derrière l'interface seule. */
    record Remote(io.ksmc.api.spi.ArtifactStorage files) implements io.ksmc.api.spi.ArtifactStorage {
        public java.util.Optional<java.io.InputStream> open(String key) throws IOException {
            return files.open(key);
        }

        public void write(String key, java.io.InputStream content) throws IOException {
            files.write(key, content);
        }

        public boolean exists(String key) throws IOException {
            return files.exists(key);
        }

        public long size(String key) throws IOException {
            return files.size(key);
        }

        public long lastModified(String key) throws IOException {
            return files.lastModified(key);
        }

        public void delete(String keyOrPrefix) throws IOException {
            files.delete(keyOrPrefix);
        }

        public java.util.List<String> list(String prefix) throws IOException {
            return files.list(prefix);
        }
    }

    @Test
    void templatesOnS3AreSavedAndComeBackThroughTheVolume(@org.junit.jupiter.api.io.TempDir Path bucket) throws Exception {
        Remote s3 = new Remote(new FileArtifactStorage(bucket));
        io.ksmc.controller.storage.StorageMigration.moveTemplates(data, s3);
        backups = new NetworkBackups(client, "test", s3, data, results::add, () -> restarts++, Runnable::run, clock);
        String id = backup();
        s3.write("templates/lobby/default/server.properties", new java.io.ByteArrayInputStream("motd=après".getBytes()));
        backups.restore(id);
        NetworkBackups.applyPending(client, "test", data);
        io.ksmc.controller.storage.StorageMigration.moveTemplates(data, s3);
        try (var in = s3.open("templates/lobby/default/server.properties").orElseThrow()) {
            assertThat(new String(in.readAllBytes())).isEqualTo("motd=avant");
        }
        assertThat(data.resolve("templates")).doesNotExist();
    }

    @Test
    void newClusterGetsItsResourcesExceptThoseOfHelm() throws Exception {
        task("du-chart", 512, "Helm");
        KsmcModule module = new KsmcModule();
        module.setMetadata(new ObjectMetaBuilder().withName("queue").withNamespace("test").build());
        module.setSpec(new KsmcModuleSpec());
        module.getSpec().enabled = false;
        client.resource(module).create();
        backups.restore(backup());
        client.resources(ServiceTask.class).inNamespace("test").delete();
        client.resource(module).delete();

        NetworkBackups.applyPending(client, "test", data);
        assertThat(task("lobby").getSpec().memoryMb).isEqualTo(1024);
        assertThat(task("lobby").getMetadata().getAnnotations()).containsEntry("note", "gardée");
        assertThat(task("du-chart")).isNull();
        assertThat(client.resources(KsmcModule.class).inNamespace("test").withName("queue").get().getSpec().enabled).isFalse();
    }

    @Test
    void interruptedRestoreResumes() throws Exception {
        backups.restore(backup());
        // arrêt après le remplacement des templates : ils ne sont plus dans la préparation
        file("restore-ready/templates/x", "x");
        NetworkBackups.applyPending(client, "test", data);
        assertThat(data.resolve("templates/x")).exists();

        file("restore-ready/module-data/permissions/groups.json", "repris");
        NetworkBackups.applyPending(client, "test", data);
        assertThat(data.resolve("templates/x")).as("templates déjà remplacés, pas effacés").exists();
        assertThat(data.resolve("module-data/permissions/groups.json")).hasContent("repris");
    }

    @Test
    void onlyNetworkBackupsCanBeUploadedOrRestored() throws Exception {
        assertThatThrownBy(() -> backups.upload(new ByteArrayInputStream("pas un zip".getBytes()))).isInstanceOf(BackupException.class);
        ByteArrayOutputStream world = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(world)) {
            zip.putNextEntry(new ZipEntry("world/level.dat"));
        }
        assertThatThrownBy(() -> backups.upload(new ByteArrayInputStream(world.toByteArray()))).isInstanceOf(BackupException.class);
        assertThat(backups.list()).isEmpty();

        byte[] archive = backups.open(backup()).orElseThrow().readAllBytes();
        String uploaded = backups.upload(new ByteArrayInputStream(archive));
        assertThat(backups.list()).extracting(BackupManager.Info::id).contains(uploaded);

        Files.write(data.resolve("backups/_network/" + uploaded + ".zip"), world.toByteArray());
        backups.restore(uploaded);
        assertThat(backups.operation().error()).contains("incomplète");
        assertThat(restarts).isZero();
        assertThat(data.resolve("restore-ready")).doesNotExist();
        assertThatThrownBy(() -> backups.restore("20200101-000000")).isInstanceOf(BackupException.class);
        try (var files = Files.list(data)) {
            assertThat(files.map(p -> p.getFileName().toString())).noneMatch(n -> n.endsWith(".ksmc-tmp"));
        }
    }

    @Test
    void scheduleKeepsTheLastOnesAndRetriesLater() throws Exception {
        NetworkBackupScheduler scheduler = new NetworkBackupScheduler(backups,
                Map.of("KSMC_NETWORK_BACKUP_SCHEDULE", "0 4 * * *", "KSMC_NETWORK_BACKUP_KEEP", "2"), clock);
        scheduler.tick();
        assertThat(backups.list()).as("occurrence d'hier, avant l'installation").isEmpty();
        backup();
        for (String day : List.of("16", "17", "18")) {
            now = Instant.parse("2026-12-" + day + "T04:00:10Z");
            scheduler.tick();
            scheduler.tick();
        }
        assertThat(backups.list()).extracting(BackupManager.Info::id)
                .containsExactly("20261218-040010", "20261217-040010", "20261216-035000-manual");

        results.clear();
        Files.delete(data.resolve("backups/_network/20261218-040010.zip"));
        Files.move(data.resolve("backups"), data.resolve("mis-de-cote"));
        Files.writeString(data.resolve("backups"), "bloque l'écriture");
        NetworkBackupScheduler restarted = new NetworkBackupScheduler(backups, Map.of("KSMC_NETWORK_BACKUP_SCHEDULE", "* * * * *"), clock);
        now = now.plusSeconds(60);
        restarted.tick();
        restarted.tick();
        assertThat(results).as("pas de nouvel essai immédiat").containsExactly(false);
        assertThat(backups.operation().error()).isNotBlank();
    }
}
