package io.ksmc.api.module;

import io.ksmc.wire.messaging.KeyValueApi;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Copie les entrées d'un module dans un bucket signé ({@link ModuleContext#signedKv}) lu par les services. Le module fait
 * autorité : toute différence (NATS indisponible lors d'une modification, NATS recréé, entrée altérée) est corrigée.
 *
 * <p>Usage : {@link #start()} dans {@code onEnable}, {@link #changed(String)} après chaque modification, {@link #stop()} dans
 * {@code onDisable}.
 */
public final class SignedMirror {
    private static final int RETRY_SECONDS = 5;
    private static final int RESYNC_SECONDS = 300;

    private final ModuleContext ctx;
    private final String bucket;
    private final Supplier<Map<String, String>> entries;
    private final Runnable onConnected;
    private final ScheduledExecutorService worker;
    private boolean watching;

    /**
     * @param entries     copie des entrées actuelles (clé → texte), appelée depuis plusieurs threads
     * @param onConnected appelé une fois la messagerie disponible, pour les abonnements du module ; rappelé s'il échoue
     */
    public SignedMirror(ModuleContext ctx, String bucket, Supplier<Map<String, String>> entries, Runnable onConnected) {
        this.ctx = ctx;
        this.bucket = bucket;
        this.entries = entries;
        this.onConnected = onConnected;
        this.worker = Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().name("ksmc-mirror-" + bucket).factory());
    }

    public void start() {
        ctx.registry().onDisable(worker::shutdownNow);
        worker.execute(this::resync);
    }

    /** L'entrée a changé ou disparu : la publier, en réessayant si NATS est indisponible. */
    public void changed(String key) {
        submit(() -> {
            try {
                publish(ctx.signedKv(bucket), key, entries.get().get(key));
            } catch (RuntimeException e) {
                ctx.logger().warn("{} {} enregistré, diffusion retardée : {}", bucket, key, e.getMessage());
                schedule(() -> changed(key), RETRY_SECONDS);
            }
        });
    }

    /**
     * L'arrêt du controller passe aussi par {@code onDisable} : le bucket n'est vidé que si le module est vraiment désactivé
     * ou supprimé.
     */
    public void stop() {
        worker.shutdownNow();
        try {
            worker.awaitTermination(5, TimeUnit.SECONDS);
            var resource = ctx.kubernetes().resources(io.ksmc.api.model.KsmcModule.class).inNamespace(ctx.namespace())
                    .withName(ctx.descriptor().id).get();
            if (resource != null && resource.getMetadata().getDeletionTimestamp() == null && resource.getSpec().enabled) {
                return;
            }
            KeyValueApi kv = ctx.signedKv(bucket);
            for (String key : entries.get().keySet()) {
                kv.delete(key);
            }
            ctx.logger().info("Module désactivé : {} retiré des serveurs (données conservées)", bucket);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            ctx.logger().warn("{} non retiré des serveurs : {}", bucket, e.getMessage());
        }
    }

    /** Écrit l'entrée si le bucket ne contient pas déjà la bonne. */
    private static void publish(KeyValueApi kv, String key, String expected) {
        KeyValueApi.Entry current = kv.get(key);
        if (Objects.equals(expected, current == null ? null : current.valueAsString())) {
            return;
        }
        if (expected == null) {
            kv.delete(key);
        } else {
            kv.put(key, expected.getBytes(StandardCharsets.UTF_8));
        }
    }

    private void resync() {
        int next = RESYNC_SECONDS;
        try {
            KeyValueApi kv = ctx.signedKv(bucket);
            if (!watching) {
                onConnected.run();
                // Entrée altérée ou périmée (aussi celles d'un module remis à zéro) : rétablie aussitôt.
                kv.watchWithCurrent(">", e -> {
                    if (!Objects.equals(entries.get().get(e.key), e.valueAsString())) {
                        changed(e.key);
                    }
                });
                watching = true;
            }
            entries.get().forEach((key, value) -> publish(kv, key, value));
        } catch (RuntimeException e) {
            ctx.logger().warn("Diffusion de {} impossible pour l'instant : {}", bucket, e.getMessage());
            next = RETRY_SECONDS;
        }
        schedule(this::resync, next);
    }

    private void submit(Runnable task) {
        schedule(task, 0);
    }

    private void schedule(Runnable task, int seconds) {
        try {
            worker.schedule(task, seconds, TimeUnit.SECONDS);
        } catch (RejectedExecutionException stopped) {
            // module arrêté : le prochain démarrage resynchronise
        }
    }
}
