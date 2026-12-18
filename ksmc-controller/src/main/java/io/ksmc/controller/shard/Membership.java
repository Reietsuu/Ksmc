package io.ksmc.controller.shard;

import io.fabric8.kubernetes.api.model.coordination.v1.Lease;
import io.fabric8.kubernetes.api.model.coordination.v1.LeaseBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientException;
import io.fabric8.kubernetes.client.informers.SharedIndexInformer;
import io.ksmc.api.model.Ksmc;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Controllers actifs en parallèle : chaque réplica tient un Lease {@code ksmc-member-<pod>} et traite les ressources dont il est le
 * propriétaire par hachage de rendez-vous parmi les membres vivants. Un membre nouveau ne prend sa part qu'après une période
 * d'observation ; un membre qui ne renouvelle plus son Lease perd la sienne à son expiration. Un membre « exclusif » (coordinateur
 * avec des extensions de modules) prend tout.
 */
public final class Membership implements Ownership, AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger(Membership.class);
    public static final String PREFIX = "ksmc-member-";
    public static final String LABEL = Ksmc.GROUP + "/member";
    public static final String EXCLUSIVE = Ksmc.GROUP + "/exclusive";

    public record Timing(Duration lease, Duration renew, Duration warmup) {
        public static final Timing DEFAULT = new Timing(Duration.ofSeconds(15), Duration.ofSeconds(5), Duration.ofSeconds(10));
    }

    public record Member(String id, Instant acquired, Instant renewed, boolean exclusive) {
    }

    private final KubernetesClient client;
    private final String namespace;
    private final String id;
    private final Clock clock;
    private final Timing timing;
    private final Runnable onLost;
    private final ScheduledExecutorService renewer = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "ksmc-membership");
        t.setDaemon(true);
        return t;
    });
    private SharedIndexInformer<Lease> informer;
    private volatile boolean exclusive;
    private volatile Instant renewedAt;

    public Membership(KubernetesClient client, String namespace, String id, Clock clock, Timing timing, Runnable onLost) {
        this.client = client;
        this.namespace = namespace;
        this.id = id;
        this.clock = clock;
        this.timing = timing;
        this.onLost = onLost;
    }

    public String id() {
        return id;
    }

    public Membership start() {
        Instant now = clock.instant();
        client.leases().inNamespace(namespace).resource(lease(now, now)).forceConflicts().fieldManager("ksmc-membership").serverSideApply();
        renewedAt = now;
        informer = client.leases().inNamespace(namespace).withLabel(LABEL).inform();
        long period = timing.renew().toMillis();
        renewer.scheduleAtFixedRate(this::renew, period, period, TimeUnit.MILLISECONDS);
        LOG.info("Membre {} des controllers actifs", id);
        return this;
    }

    /** Coordinateur avec des extensions de modules : il prend toutes les ressources. */
    public void exclusive(boolean value) {
        if (exclusive != value) {
            exclusive = value;
            renew();
        }
    }

    private Lease lease(Instant acquired, Instant renewed) {
        return new LeaseBuilder()
                .withNewMetadata().withName(PREFIX + id).withNamespace(namespace)
                    .addToLabels(LABEL, "true").addToLabels(Ksmc.LABEL_MANAGED_BY, Ksmc.MANAGED_BY)
                    .addToAnnotations(EXCLUSIVE, String.valueOf(exclusive)).endMetadata()
                .withNewSpec().withHolderIdentity(id).withLeaseDurationSeconds((int) timing.lease().toSeconds())
                    .withAcquireTime(acquired.atZone(ZoneOffset.UTC)).withRenewTime(renewed.atZone(ZoneOffset.UTC))
                .endSpec().build();
    }

    private void renew() {
        Instant now = clock.instant();
        try {
            Lease current = client.leases().inNamespace(namespace).withName(PREFIX + id).get();
            Instant acquired = current == null ? now : parse(current.getSpec().getAcquireTime());
            client.leases().inNamespace(namespace).resource(lease(acquired == null ? now : acquired, now))
                    .forceConflicts().fieldManager("ksmc-membership").serverSideApply();
            renewedAt = now;
        } catch (KubernetesClientException | IllegalStateException e) {
            LOG.warn("Lease de membre non renouvelé : {}", e.getMessage());
            if (renewedAt != null && Duration.between(renewedAt, now).compareTo(timing.lease()) > 0) {
                // les autres membres ont repris notre part : ne plus rien écrire
                LOG.error("Lease de membre expiré : arrêt");
                onLost.run();
            }
        }
    }

    @Override
    public boolean owns(String key) {
        if (renewedAt == null || Duration.between(renewedAt, clock.instant()).compareTo(timing.lease()) > 0) {
            return false;
        }
        List<Member> members = members();
        return owner(members, key, clock.instant(), timing).map(id::equals).orElse(false);
    }

    public List<Member> members() {
        List<Member> out = new ArrayList<>();
        if (informer == null) {
            return out;
        }
        for (Lease l : informer.getStore().list()) {
            if (l.getSpec() == null || l.getSpec().getHolderIdentity() == null) {
                continue;
            }
            Map<String, String> ann = l.getMetadata().getAnnotations();
            out.add(new Member(l.getSpec().getHolderIdentity(), parse(l.getSpec().getAcquireTime()), parse(l.getSpec().getRenewTime()),
                    ann != null && "true".equals(ann.get(EXCLUSIVE))));
        }
        return out;
    }

    static Instant parse(java.time.ZonedDateTime t) {
        return t == null ? null : t.toInstant();
    }

    /** Propriétaire d'une clé : parmi les membres vivants (exclusifs d'abord, puis observés assez longtemps), le meilleur score. */
    public static Optional<String> owner(Collection<Member> members, String key, Instant now, Timing timing) {
        List<Member> alive = members.stream()
                .filter(m -> m.renewed() != null && !m.renewed().plus(timing.lease()).isBefore(now)).toList();
        List<Member> candidates = alive.stream().filter(Member::exclusive).toList();
        if (candidates.isEmpty()) {
            candidates = alive.stream().filter(m -> m.acquired() != null && !m.acquired().plus(timing.warmup()).isAfter(now)).toList();
        }
        if (candidates.isEmpty()) {
            candidates = alive;
        }
        return candidates.stream().max(java.util.Comparator.comparingLong((Member m) -> score(m.id(), key)).thenComparing(Member::id))
                .map(Member::id);
    }

    /** FNV-1a 64 bits suivi d'un brassage (splitmix64) : répartition uniforme et identique sur tous les réplicas. */
    static long score(String member, String key) {
        long h = 0xcbf29ce484222325L;
        for (byte b : (member + "\u0000" + key).getBytes(StandardCharsets.UTF_8)) {
            h ^= b & 0xff;
            h *= 0x100000001b3L;
        }
        h ^= h >>> 30;
        h *= 0xbf58476d1ce4e5b9L;
        h ^= h >>> 27;
        h *= 0x94d049bb133111ebL;
        return h ^ (h >>> 31);
    }

    @Override
    public void close() {
        renewer.shutdownNow();
        if (informer != null) {
            informer.close();
        }
        try {
            client.leases().inNamespace(namespace).withName(PREFIX + id).delete();
        } catch (KubernetesClientException e) {
            LOG.warn("Lease de membre non supprimé : {}", e.getMessage());
        }
    }
}
