package io.ksmc.controller.leader;

import io.fabric8.kubernetes.api.model.Pod;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientException;
import io.fabric8.kubernetes.client.dsl.base.PatchContext;
import io.fabric8.kubernetes.client.dsl.base.PatchType;
import io.fabric8.kubernetes.client.extended.leaderelection.LeaderCallbacks;
import io.fabric8.kubernetes.client.extended.leaderelection.LeaderElectionConfigBuilder;
import io.fabric8.kubernetes.client.extended.leaderelection.LeaderElector;
import io.fabric8.kubernetes.client.extended.leaderelection.resourcelock.LeaseLock;
import io.ksmc.api.model.Ksmc;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Désigne le controller actif parmi les réplicas (Lease {@code ksmc-controller}). Tout le reste du processus ne démarre
 * qu'après {@link #await()} : son état en mémoire suppose une instance unique.
 */
public final class Leadership implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger(Leadership.class);

    public static final String LEASE = "ksmc-controller";

    /** Durées du verrou ; l'actif abandonne ({@code renew}) avant qu'un autre puisse le prendre ({@code lease}). */
    record Timing(Duration lease, Duration renew, Duration retry) {
        static final Timing DEFAULT = new Timing(Duration.ofSeconds(15), Duration.ofSeconds(10), Duration.ofSeconds(2));
    }

    private final KubernetesClient client;
    private final String namespace;
    private final String pod;
    private final Runnable onLost;
    private final CompletableFuture<Void> elected = new CompletableFuture<>();
    private final LeaderElector elector;
    private volatile String leader = "";
    private volatile boolean closing;
    private CompletableFuture<?> running;

    /** @param onLost appelé si le verrou est perdu ; doit arrêter le processus sans délai */
    public Leadership(KubernetesClient client, String namespace, String pod, Runnable onLost) {
        this(client, namespace, pod, onLost, Timing.DEFAULT);
    }

    Leadership(KubernetesClient client, String namespace, String pod, Runnable onLost, Timing timing) {
        this.client = client;
        this.namespace = namespace;
        this.pod = pod;
        this.onLost = onLost;
        this.elector = client.leaderElector().withConfig(new LeaderElectionConfigBuilder()
                .withName(LEASE)
                .withLock(new LeaseLock(namespace, LEASE, pod))
                .withLeaseDuration(timing.lease()).withRenewDeadline(timing.renew()).withRetryPeriod(timing.retry())
                .withReleaseOnCancel(true)
                .withLeaderCallbacks(new LeaderCallbacks(() -> elected.complete(null), this::stopped, this::leaderChanged))
                .build()).build();
    }

    public Leadership start() {
        // Conteneur relancé dans le même Pod : il ne doit plus recevoir le trafic avant d'être réélu et prêt.
        try {
            label(pod, null);
        } catch (KubernetesClientException e) {
            LOG.warn("Label {} non retiré : {}", Ksmc.LABEL_LEADER, e.getMessage());
        }
        running = elector.start();
        return this;
    }

    private void leaderChanged(String identity) {
        leader = identity == null ? "" : identity;
        if (!leader.isEmpty()) {
            LOG.info(leader.equals(pod) ? "Ce controller est actif" : "En attente : le controller actif est {}", leader);
        }
    }

    private void stopped() {
        if (elected.isDone() && !closing) {
            LOG.error("Verrou {} perdu : arrêt immédiat", LEASE);
            onLost.run();
        }
    }

    /** Vrai si un autre controller est actif : celui-ci est un remplaçant prêt à prendre le relais. */
    public boolean hasOtherLeader() {
        return !leader.isEmpty() && !leader.equals(pod);
    }

    /** Bloque jusqu'à ce que ce controller soit l'actif. */
    public void await() {
        elected.join();
    }

    /** Dirige le Service vers ce Pod. À appeler une fois l'API prête. */
    public void publish() {
        for (Pod other : client.pods().inNamespace(namespace).withLabel(Ksmc.LABEL_LEADER).list().getItems()) {
            if (!other.getMetadata().getName().equals(pod)) {
                label(other.getMetadata().getName(), null);
            }
        }
        label(pod, "true");
    }

    private void label(String name, String value) {
        String json = "{\"metadata\":{\"labels\":{\"" + Ksmc.LABEL_LEADER + "\":" + (value == null ? "null" : "\"" + value + "\"") + "}}}";
        try {
            client.pods().inNamespace(namespace).withName(name).patch(PatchContext.of(PatchType.JSON_MERGE), json);
        } catch (KubernetesClientException e) {
            if (value != null || e.getCode() != 404) {
                throw e;
            }
        }
    }

    /** Rend le verrou pour que le remplaçant n'attende pas son expiration. À appeler après l'arrêt de tout le reste. */
    @Override
    public void close() {
        closing = true;
        if (running != null) {
            running.cancel(true);
            try {
                elector.release();
            } catch (RuntimeException e) {
                LOG.warn("Verrou non rendu, il expirera : {}", e.getMessage());
            }
        }
    }
}
