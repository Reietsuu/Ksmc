package io.ksmc.wrapper;

import io.ksmc.wire.manifest.BackupRequest;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Sauvegarde à chaud du dossier du service. Les écritures du monde sont suspendues pendant l'archive, envoyée en flux
 * au controller : rien n'est copié sur le volume du service.
 */
final class Backup {
    interface Console {
        void send(String command) throws IOException;
    }

    static final String SAVE_OFF = "save-off";
    static final String SAVE_ALL = "save-all flush";
    static final String SAVE_ON = "save-on";
    /** Recréés par le serveur ou par l'installation du logiciel. */
    private static final List<String> ALWAYS_EXCLUDED =
            Arrays.asList(".ksmc/", "logs/", "cache/", "libraries/", "versions/");

    private final WrapperEnv env;
    private final Console console;
    private final AtomicBoolean running = new AtomicBoolean();
    private volatile boolean savesPaused;
    /** Attente de la fin des écritures : intervalle, mesures stables exigées, mesures au plus. */
    long settleIntervalMs = 1000;
    int settleStable = 3;
    int settleMax = 60;

    Backup(WrapperEnv env, Console console) {
        this.env = env;
        this.console = console;
    }

    static List<String> excludes(List<String> configured) {
        List<String> all = new ArrayList<String>(ALWAYS_EXCLUDED);
        if (configured != null) {
            all.addAll(configured);
        }
        return all;
    }

    /** Vrai entre {@code save-off} et {@code save-on}. */
    boolean savesPaused() {
        return savesPaused;
    }

    /** Lance la sauvegarde en arrière-plan ; lève une erreur si elle est refusée. */
    void start(final BackupRequest request, final boolean minecraftServer) throws IOException {
        if (request == null || request.id == null || !request.id.matches(BackupRequest.ID_PATTERN)) {
            throw new IOException("invalid backup request");
        }
        if (!running.compareAndSet(false, true)) {
            throw new IOException("a backup is already running");
        }
        Thread t = new Thread(new Runnable() {
            public void run() {
                try {
                    execute(request, minecraftServer);
                } finally {
                    running.set(false);
                }
            }
        }, "ksmc-backup");
        t.setDaemon(true);
        t.start();
    }

    private void execute(BackupRequest request, boolean minecraftServer) {
        final List<String> excludes = excludes(request.excludes);
        String url = "/internal/v1/services/" + env.namespace + "/" + env.service + "/backups/" + request.id;
        InternalClient client = new InternalClient(env);
        try {
            if (minecraftServer) {
                savesPaused = true;
                console.send(SAVE_OFF);
                console.send(SAVE_ALL);
                settle(excludes);
            }
            client.putStream(url, new InternalClient.Body() {
                public void writeTo(OutputStream out) throws IOException {
                    IoUtil.zipTree(env.serverDir, out, excludes);
                }
            });
            Log.info("sauvegarde " + request.id + " envoyée");
        } catch (Exception e) {
            Log.warn("échec de la sauvegarde " + request.id + " : " + e);
            try {
                client.putText(url + "/error", String.valueOf(e.getMessage()));
            } catch (IOException ignored) {
                // le controller abandonne la demande après son délai
            }
        } finally {
            if (savesPaused) {
                savesPaused = false;
                try {
                    console.send(SAVE_ON);
                } catch (IOException ignored) {
                    // serveur arrêté
                }
            }
        }
    }

    private volatile boolean frozen;
    private final Object thawed = new Object();
    private volatile boolean thawRequested;

    /**
     * Suspend les écritures pour un snapshot du volume, en arrière-plan. Les écritures reprennent à {@link #thaw()} ou après
     * {@code seconds} au plus : un controller qui disparaît ne laisse pas le serveur sans sauvegarde.
     */
    void freeze(final int seconds, final boolean minecraftServer) throws IOException {
        if (seconds < 1 || seconds > 600) {
            throw new IOException("invalid freeze duration");
        }
        if (!running.compareAndSet(false, true)) {
            throw new IOException("a backup is already running");
        }
        thawRequested = false;
        frozen = false;
        Thread t = new Thread(new Runnable() {
            public void run() {
                long deadline = System.currentTimeMillis() + seconds * 1000L;
                try {
                    if (minecraftServer) {
                        savesPaused = true;
                        console.send(SAVE_OFF);
                        console.send(SAVE_ALL);
                        settle(excludes(null));
                    }
                    frozen = true;
                    synchronized (thawed) {
                        while (!thawRequested && System.currentTimeMillis() < deadline) {
                            thawed.wait(Math.max(1, deadline - System.currentTimeMillis()));
                        }
                    }
                    if (!thawRequested) {
                        Log.warn("snapshot : reprise des écritures après " + seconds + " s sans réponse du controller");
                    }
                } catch (Exception e) {
                    Log.warn("snapshot : " + e);
                } finally {
                    frozen = false;
                    resumeSaves();
                    running.set(false);
                }
            }
        }, "ksmc-freeze");
        t.setDaemon(true);
        t.start();
    }

    void requireFrozen() throws IOException {
        if (!frozen) {
            throw new IOException("writes are not suspended yet");
        }
    }

    void thaw() {
        synchronized (thawed) {
            thawRequested = true;
            thawed.notifyAll();
        }
    }

    private void resumeSaves() {
        if (savesPaused) {
            savesPaused = false;
            try {
                console.send(SAVE_ON);
            } catch (IOException ignored) {
                // serveur arrêté
            }
        }
    }

    /** Attend que le serveur ait fini d'écrire : le wrapper ne lit pas la console, il observe les fichiers. */
    private void settle(List<String> excludes) throws InterruptedException {
        long last = IoUtil.fingerprint(env.serverDir, excludes);
        int stable = 0;
        for (int i = 0; i < settleMax; i++) {
            Thread.sleep(settleIntervalMs);
            long now = IoUtil.fingerprint(env.serverDir, excludes);
            stable = now == last ? stable + 1 : 0;
            last = now;
            if (stable >= settleStable) {
                return;
            }
        }
        Log.warn("des fichiers changent encore : sauvegarde faite malgré tout");
    }
}
