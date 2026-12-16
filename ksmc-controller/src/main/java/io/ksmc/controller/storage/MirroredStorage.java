package io.ksmc.controller.storage;

import io.ksmc.api.spi.ArtifactStorage;
import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Stockage local recopié en arrière-plan vers un stockage distant. Un fichier perdu en local reste listé et lisible depuis sa copie ;
 * seul {@link #delete} supprime une copie. L'écriture n'attend pas la copie : un stockage distant en panne ne bloque rien.
 */
public final class MirroredStorage implements ArtifactStorage, AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger(MirroredStorage.class);
    static final Duration INTERVAL = Duration.ofMinutes(1);
    static final Duration MAX_INTERVAL = Duration.ofMinutes(15);
    /** Relecture de la liste distante, pour voir ce qui y a été supprimé par un autre moyen. */
    static final Duration REFRESH = Duration.ofMinutes(30);

    /** Résultat d'une copie ; {@code error} vaut {@code null} si elle a réussi. */
    @FunctionalInterface
    public interface Listener {
        void copied(String key, String error);
    }

    private final ArtifactStorage local;
    private final ArtifactStorage remote;
    private final String prefix;
    private final Clock clock;
    /** Contenu distant connu (clé → taille). */
    private final Map<String, Long> copies = new ConcurrentHashMap<>();
    private final Semaphore wake = new Semaphore(0);
    private volatile Instant refreshed;
    private volatile long missing;
    private Listener listener = (key, error) -> { };
    private Thread thread;

    /** @param prefix clés recopiées, ex. {@code backups/} */
    public MirroredStorage(ArtifactStorage local, ArtifactStorage remote, String prefix, Clock clock) {
        this.local = local;
        this.remote = remote;
        this.prefix = prefix;
        this.clock = clock;
    }

    public MirroredStorage onCopy(Listener l) {
        listener = l;
        return this;
    }

    public MirroredStorage start() {
        thread = Thread.ofVirtual().name("ksmc-mirror").start(() -> {
            Duration wait = INTERVAL;
            while (!Thread.currentThread().isInterrupted()) {
                try {
                    sync();
                    wait = INTERVAL;
                } catch (IOException | RuntimeException e) {
                    if (Thread.currentThread().isInterrupted()) {
                        return;
                    }
                    LOG.warn("Copie vers le stockage distant : {} (nouvel essai dans {} min)", e.getMessage(), wait.toMinutes());
                    wait = wait.multipliedBy(2).compareTo(MAX_INTERVAL) > 0 ? MAX_INTERVAL : wait.multipliedBy(2);
                }
                try {
                    if (wake.tryAcquire(wait.toMillis(), TimeUnit.MILLISECONDS)) {
                        wake.drainPermits();
                    }
                } catch (InterruptedException e) {
                    return;
                }
            }
        });
        return this;
    }

    @Override
    public void close() {
        if (thread != null) {
            thread.interrupt();
        }
    }

    /** Copie ce qui manque, en commençant par le plus récent. S'arrête au premier échec. */
    void sync() throws IOException {
        Map<String, Long> files = local.sizes(prefix);
        missing = files.keySet().stream().filter(k -> !isCopied(k, files.get(k))).count();
        if (refreshed == null || Duration.between(refreshed, clock.instant()).compareTo(REFRESH) >= 0) {
            Map<String, Long> found = remote.sizes(prefix);
            copies.keySet().retainAll(found.keySet());
            copies.putAll(found);
            refreshed = clock.instant();
        }
        List<String> todo = files.keySet().stream().filter(k -> !isCopied(k, files.get(k)))
                .sorted(Comparator.comparing((String k) -> k.substring(k.lastIndexOf('/') + 1)).reversed()).toList();
        missing = todo.size();
        for (String key : todo) {
            copy(key);
            missing--;
        }
    }

    private void copy(String key) throws IOException {
        Optional<InputStream> content = local.open(key);
        if (content.isEmpty()) {
            return; // supprimé entre-temps
        }
        long size = local.size(key);
        try (InputStream in = content.get()) {
            remote.write(key, in);
        } catch (IOException | RuntimeException e) {
            if (!Thread.currentThread().isInterrupted()) {
                listener.copied(key, e.getMessage() == null ? e.toString() : e.getMessage());
            }
            throw e;
        }
        copies.put(key, size);
        if (!local.exists(key)) { // supprimé pendant l'envoi
            remote.delete(key);
            copies.remove(key);
            return;
        }
        listener.copied(key, null);
    }

    private boolean isCopied(String key, long size) {
        Long copy = copies.get(key);
        return copy != null && copy == size;
    }

    /** Vrai si la copie distante de cette clé est connue et complète. */
    public boolean isCopied(String key) throws IOException {
        long size = local.size(key);
        return size < 0 ? copies.containsKey(key) : isCopied(key, size);
    }

    /** Nombre de fichiers locaux sans copie distante. */
    public long missing() {
        return missing;
    }

    @Override
    public Optional<InputStream> open(String key) throws IOException {
        Optional<InputStream> in = local.open(key);
        return in.isPresent() || !copies.containsKey(key) ? in : remote.open(key);
    }

    @Override
    public void write(String key, InputStream content) throws IOException {
        local.write(key, content);
        if (key.startsWith(prefix)) {
            wake.release();
        }
    }

    @Override
    public boolean exists(String key) throws IOException {
        return local.exists(key) || copies.containsKey(key);
    }

    @Override
    public long size(String key) throws IOException {
        long size = local.size(key);
        return size >= 0 ? size : copies.getOrDefault(key, -1L);
    }

    @Override
    public long lastModified(String key) throws IOException {
        long time = local.lastModified(key);
        return time >= 0 || !copies.containsKey(key) ? time : remote.lastModified(key);
    }

    /** Le local d'abord : {@link #copy} voit alors une suppression faite pendant un envoi. */
    @Override
    public void delete(String keyOrPrefix) throws IOException {
        local.delete(keyOrPrefix);
        String folder = keyOrPrefix.endsWith("/") ? keyOrPrefix : keyOrPrefix + "/";
        for (String key : List.copyOf(copies.keySet())) {
            if (key.equals(keyOrPrefix) || key.startsWith(folder)) {
                remote.delete(key);
                copies.remove(key);
            }
        }
    }

    @Override
    public List<String> list(String under) throws IOException {
        Set<String> keys = new TreeSet<>(local.list(under));
        copies.keySet().stream().filter(k -> k.startsWith(under)).forEach(keys::add);
        return List.copyOf(keys);
    }

    @Override
    public Map<String, Long> sizes(String under) throws IOException {
        Map<String, Long> out = new TreeMap<>();
        copies.forEach((k, size) -> {
            if (k.startsWith(under)) {
                out.put(k, size);
            }
        });
        out.putAll(local.sizes(under));
        return out;
    }
}
