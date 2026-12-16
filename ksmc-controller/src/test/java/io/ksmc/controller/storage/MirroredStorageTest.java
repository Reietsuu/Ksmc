package io.ksmc.controller.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Proxy;
import java.lang.reflect.InvocationTargetException;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import io.ksmc.api.spi.ArtifactStorage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MirroredStorageTest {
    static final String OLD = "backups/prod/survie-1/20261214-030000.zip";
    static final String NEW = "backups/prod/lobby-1/20261215-030000.zip";
    @TempDir
    Path tmp;
    FileArtifactStorage local;
    FileArtifactStorage remote;
    boolean down;
    Runnable duringWrite = () -> { };
    MirroredStorage storage;
    final List<String> copied = new ArrayList<>();

    @BeforeEach
    void setUp() throws IOException {
        local = new FileArtifactStorage(tmp.resolve("local"));
        remote = new FileArtifactStorage(tmp.resolve("remote"));
        storage = mirror();
    }

    private MirroredStorage mirror() {
        ArtifactStorage unreliable = (ArtifactStorage) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[] {ArtifactStorage.class}, (p, method, args) -> {
                    if (down) {
                        throw new IOException("stockage distant en panne");
                    }
                    try {
                        Object result = method.invoke(remote, args);
                        if (method.getName().equals("write")) {
                            duringWrite.run();
                        }
                        return result;
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
        return new MirroredStorage(local, unreliable, "backups/", Clock.systemUTC()).onCopy((k, error) -> copied.add(k + " " + error));
    }

    private static InputStream in(String s) {
        return new ByteArrayInputStream(s.getBytes());
    }

    @Test
    void existingAndNewFilesAreCopiedNewestFirst() throws IOException {
        local.write(OLD, in("ancien"));
        local.write("templates/lobby/a.txt", in("hors sauvegardes"));
        storage.write(NEW, in("nouveau"));
        assertThat(storage.isCopied(NEW)).isFalse();
        storage.sync();
        assertThat(copied).containsExactly(NEW + " null", OLD + " null");
        assertThat(remote.list("")).containsExactlyInAnyOrder(OLD, NEW);
        assertThat(storage.isCopied(NEW)).isTrue();
        assertThat(storage.missing()).isZero();
        storage.sync();
        assertThat(copied).as("pas de seconde copie").hasSize(2);
    }

    @Test
    void lostVolumeIsReadFromTheCopyWhichIsNeverDeletedByItself() throws IOException {
        storage.write(OLD, in("ancien"));
        storage.sync();
        local.delete("backups/");
        storage = mirror(); // nouveau controller, volume vide
        storage.sync();
        assertThat(storage.list("backups/prod/survie-1/")).containsExactly(OLD);
        assertThat(storage.exists(OLD)).isTrue();
        assertThat(storage.size(OLD)).isEqualTo(6);
        assertThat(storage.open(OLD).orElseThrow().readAllBytes()).asString().isEqualTo("ancien");
        storage.delete(OLD);
        assertThat(remote.list("")).isEmpty();
        assertThat(storage.list("backups/")).isEmpty();
    }

    @Test
    void remoteOutageBlocksNothingAndIsCaughtUp() throws IOException {
        storage.sync();
        down = true;
        storage.write(OLD, in("ancien"));
        assertThatThrownBy(storage::sync).hasMessageContaining("en panne");
        assertThat(copied).containsExactly(OLD + " stockage distant en panne");
        assertThat(storage.open(OLD)).isPresent();
        assertThat(storage.missing()).isEqualTo(1);
        down = false;
        storage.sync();
        assertThat(storage.isCopied(OLD)).isTrue();

        down = true;
        assertThatThrownBy(() -> storage.delete(OLD)).isInstanceOf(IOException.class);
        assertThat(storage.list("backups/")).as("encore là : la suppression est à refaire").containsExactly(OLD);
        down = false;
        storage.delete(OLD);
        assertThat(remote.list("")).isEmpty();
    }

    @Test
    void fileDeletedDuringItsCopyLeavesNothing() throws IOException {
        storage.write(OLD, in("ancien"));
        duringWrite = () -> {
            try {
                storage.delete(OLD);
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        };
        storage.sync();
        assertThat(remote.list("")).isEmpty();
        assertThat(storage.list("backups/")).isEmpty();
        assertThat(copied).isEmpty();
    }
}
