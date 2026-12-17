package io.ksmc.wrapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.ksmc.wire.manifest.BackupRequest;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BackupTest {
    static final String PATH = "/internal/v1/services/test/s/backups/20261214-030000";

    @TempDir
    Path tmp;
    Path server;
    final List<String> console = new CopyOnWriteArrayList<>();

    @BeforeEach
    void files() throws Exception {
        Files.writeString(tmp.resolve("token"), "jeton");
        server = Files.createDirectories(tmp.resolve("server"));
        for (String f : List.of("world/level.dat", "logs/latest.log", ".ksmc/manifest.json", "dynmap/a.png",
                "plugins/x/logs/keep.log")) {
            Files.createDirectories(server.resolve(f).getParent());
            Files.writeString(server.resolve(f), f);
        }
    }

    Backup backup(String url) {
        Backup b = new Backup(new WrapperEnv(url, tmp.resolve("token").toFile(), "test", "s", server.toFile(), 0, null),
                console::add);
        b.settleIntervalMs = 10;
        return b;
    }

    static BackupRequest request(String id) {
        BackupRequest r = new BackupRequest();
        r.id = id;
        r.excludes.add("dynmap/");
        return r;
    }

    @Test
    void freezeSuspendsWritesUntilThawOrTimeout() throws Exception {
        Backup b = backup("http://localhost:1");
        b.freeze(30, true);
        RunnerTest.await(() -> {
            try {
                b.requireFrozen();
                return true;
            } catch (IOException e) {
                return false;
            }
        });
        assertThat(console).containsExactly("save-off", "save-all flush");
        assertThatThrownBy(() -> b.start(request("20261214-030000"), true)).hasMessageContaining("already running");
        b.thaw();
        RunnerTest.await(() -> console.contains(Backup.SAVE_ON));
        assertThatThrownBy(b::requireFrozen).isInstanceOf(IOException.class);

        console.clear();
        b.freeze(1, true);
        RunnerTest.await(() -> console.contains(Backup.SAVE_ON));
        assertThat(console).as("reprise seule").containsExactly("save-off", "save-all flush", "save-on");
        assertThatThrownBy(() -> b.freeze(0, true)).isInstanceOf(IOException.class);
    }

    @Test
    void archivesWithSavesPausedThenResumesThem() throws Exception {
        try (FakeControllerServer controller = new FakeControllerServer()) {
            Backup b = backup(controller.url());

            b.start(request("20261214-030000"), true);

            RunnerTest.await(() -> console.contains(Backup.SAVE_ON));
            assertThat(console).containsExactly("save-off", "save-all flush", "save-on");
            assertThat(b.savesPaused()).isFalse();
            List<String> entries = new ArrayList<>();
            try (var zip = new ZipInputStream(new ByteArrayInputStream(controller.uploads.get(PATH)))) {
                for (var e = zip.getNextEntry(); e != null; e = zip.getNextEntry()) {
                    entries.add(e.getName());
                }
            }
            assertThat(entries).containsExactlyInAnyOrder("world/level.dat", "plugins/x/logs/keep.log");
        }
    }

    @Test
    void proxiesReceiveNoSaveCommand() throws Exception {
        try (FakeControllerServer controller = new FakeControllerServer()) {
            backup(controller.url()).start(request("20261214-030000"), false);
            RunnerTest.await(() -> controller.uploads.containsKey(PATH));
            assertThat(console).isEmpty();
        }
    }

    @Test
    void refusesInvalidAndConcurrentRequests() throws Exception {
        Backup b = backup("http://127.0.0.1:1");
        b.settleIntervalMs = 200;
        assertThatThrownBy(() -> b.start(request("../x"), true)).isInstanceOf(IOException.class);
        b.start(request("20261214-030000"), true);
        assertThatThrownBy(() -> b.start(request("20261214-030001"), true)).hasMessageContaining("already running");
        // Controller injoignable : les sauvegardes du monde sont quand même rétablies.
        RunnerTest.await(() -> console.contains(Backup.SAVE_ON));
    }

    @Test
    void failedStreamIsCutWithoutItsFinalChunk() throws Exception {
        try (ServerSocket socket = new ServerSocket(0)) {
            CompletableFuture<String> received = CompletableFuture.supplyAsync(() -> {
                try (Socket s = socket.accept(); InputStream in = s.getInputStream()) {
                    return new String(in.readAllBytes(), StandardCharsets.ISO_8859_1);
                } catch (IOException e) {
                    return "";
                }
            });
            InternalClient client = new InternalClient(new WrapperEnv("http://127.0.0.1:" + socket.getLocalPort(),
                    tmp.resolve("token").toFile(), "test", "s", server.toFile(), 0, null));

            assertThatThrownBy(() -> client.putStream("/x", out -> {
                out.write(new byte[200 * 1024]);
                throw new IOException("disque illisible");
            })).hasMessage("disque illisible");

            assertThat(received.get(10, TimeUnit.SECONDS)).doesNotEndWith("0\r\n\r\n");
        }
    }
}
