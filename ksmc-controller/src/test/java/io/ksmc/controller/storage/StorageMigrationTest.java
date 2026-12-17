package io.ksmc.controller.storage;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StorageMigrationTest {
    @TempDir
    Path data;
    @TempDir
    Path remote;

    @Test
    void localTemplatesReplaceTheStoredOnesThenLeaveTheVolume() throws Exception {
        FileArtifactStorage s3 = new FileArtifactStorage(remote);
        s3.write("templates/old/x.txt", new ByteArrayInputStream("old".getBytes()));
        Files.createDirectories(data.resolve("templates/lobby/default"));
        Files.writeString(data.resolve("templates/lobby/default/server.properties"), "motd=hi");
        Files.writeString(data.resolve("templates/lobby/default/half.ksmc-tmp"), "partial");

        assertThat(StorageMigration.moveTemplates(data, s3)).isEqualTo(1);
        assertThat(s3.list("templates/")).containsExactly("templates/lobby/default/server.properties");
        assertThat(data.resolve("templates")).doesNotExist();
        assertThat(StorageMigration.moveTemplates(data, s3)).as("rien à refaire").isZero();
        assertThat(s3.list("templates/")).hasSize(1);
    }

    @Test
    void backupsAreCopiedOnceThenRemovedFromTheVolume() throws Exception {
        FileArtifactStorage local = new FileArtifactStorage(data);
        FileArtifactStorage s3 = new FileArtifactStorage(remote);
        local.write("backups/survie-1/20261216-030000.zip", new ByteArrayInputStream("a".getBytes()));
        local.write("backups/survie-1/20261217-030000.zip", new ByteArrayInputStream("bb".getBytes()));
        local.write("artifacts/papermc/paper.jar", new ByteArrayInputStream("jar".getBytes()));
        s3.write("backups/survie-1/20261216-030000.zip", new ByteArrayInputStream("a".getBytes()));

        assertThat(StorageMigration.copyMissing(local, s3, "backups/")).isEqualTo(1);
        assertThat(s3.list("backups/")).hasSize(2);
        assertThat(local.list("backups/")).isEmpty();
        assertThat(local.exists("artifacts/papermc/paper.jar")).as("cache non recopié").isTrue();
    }
}
