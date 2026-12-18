package io.ksmc.controller.backup;

import io.fabric8.kubernetes.client.KubernetesClient;
import io.ksmc.api.model.CloudService;
import io.ksmc.api.model.CloudServiceSpec;
import io.ksmc.api.model.Ksmc;
import io.ksmc.api.model.ServiceTask;
import io.ksmc.api.model.ServiceTaskSpec;
import io.ksmc.controller.reconciler.EventRecorder;
import io.ksmc.controller.task.ScheduleScalingStrategy;
import java.io.IOException;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Lance les sauvegardes planifiées ({@code spec.backup} des tasks statiques). Utilisé par un seul thread. */
public final class BackupScheduler implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger(BackupScheduler.class);

    static final Duration INTERVAL = Duration.ofSeconds(20);
    /** Durée pendant laquelle une sauvegarde impossible (service qui redémarre, NATS coupé) est retentée. */
    static final Duration RETRY = Duration.ofMinutes(15);
    static final int MAX_CONCURRENT = 2;

    private final KubernetesClient client;
    private final String namespace;
    private final BackupManager backups;
    private final EventRecorder events;
    private final Clock clock;
    /** Service → premier essai raté ({@link Instant#MAX} : pas encore essayé). */
    private final Map<String, Instant> due = new LinkedHashMap<>();
    private final Map<String, String> invalid = new HashMap<>();
    private Instant previous;
    private Thread thread;
    private VolumeSnapshots snapshots;
    /** Services dont le snapshot planifié est à prendre. */
    private final java.util.Set<String> snapshotsDue = new java.util.LinkedHashSet<>();

    public BackupScheduler withSnapshots(VolumeSnapshots snapshots) {
        this.snapshots = snapshots;
        return this;
    }

    public BackupScheduler(KubernetesClient client, String namespace, BackupManager backups, EventRecorder events, Clock clock) {
        this.client = client;
        this.namespace = namespace;
        this.backups = backups;
        this.events = events;
        this.clock = clock;
    }

    public BackupScheduler start() {
        thread = Thread.ofVirtual().name("ksmc-backups").start(() -> {
            while (!Thread.currentThread().isInterrupted()) {
                try {
                    tick();
                } catch (RuntimeException | IOException e) {
                    LOG.warn("Planification des sauvegardes : {}", e.toString());
                }
                try {
                    Thread.sleep(INTERVAL);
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

    void tick() throws IOException {
        backups.expire();
        Instant now = clock.instant();
        for (ServiceTask task : client.resources(ServiceTask.class).inNamespace(namespace).list().getItems()) {
            ServiceTaskSpec spec = task.getSpec();
            if (spec == null || spec.backup == null || !spec.staticServices) {
                continue;
            }
            Optional<Instant> last = lastOccurrence(task, now);
            if (last.isEmpty() || (previous != null && !last.get().isAfter(previous))) {
                continue;
            }
            for (CloudService svc : services(task)) {
                if (previous != null && spec.backup.volumeSnapshots != null && snapshots != null) {
                    snapshotsDue.add(svc.getMetadata().getName());
                }
                if (!spec.backup.archives) {
                    continue;
                }
                // Premier tour : seule une occurrence manquée d'un service déjà sauvegardé est rattrapée.
                if (previous != null || missed(svc, last.get())) {
                    due.putIfAbsent(svc.getMetadata().getName(), Instant.MAX);
                }
            }
        }
        previous = now;
        runDue(now);
        runSnapshots();
    }

    private void runSnapshots() {
        for (Iterator<String> it = snapshotsDue.iterator(); it.hasNext();) {
            String name = it.next();
            it.remove();
            CloudService svc = client.resources(CloudService.class).inNamespace(namespace).withName(name).get();
            if (svc == null) {
                continue;
            }
            try {
                snapshots.take(svc, false);
                ServiceTask task = client.resources(ServiceTask.class).inNamespace(namespace).withName(svc.getSpec().task).get();
                if (task != null && task.getSpec().backup != null && task.getSpec().backup.volumeSnapshots != null) {
                    Integer keep = task.getSpec().backup.volumeSnapshots.keep;
                    snapshots.expire(svc, keep != null ? keep : task.getSpec().backup.keep);
                }
            } catch (BackupException | RuntimeException e) {
                events.warning(svc, "VolumeSnapshotFailed", e.getMessage());
            }
        }
    }

    private Optional<Instant> lastOccurrence(ServiceTask task, Instant now) {
        ServiceTaskSpec.Backup b = task.getSpec().backup;
        String name = task.getMetadata().getName();
        try {
            Optional<Instant> last = ScheduleScalingStrategy.lastExecution(b.schedule, b.timeZone, now);
            invalid.remove(name);
            return last;
        } catch (IllegalArgumentException | DateTimeException e) {
            String expression = b.schedule + " " + b.timeZone;
            if (!expression.equals(invalid.put(name, expression))) {
                events.warning(task, "BackupScheduleInvalid", expression + ": " + e.getMessage());
            }
            return Optional.empty();
        }
    }

    private List<CloudService> services(ServiceTask task) {
        return client.resources(CloudService.class).inNamespace(namespace)
                .withLabel(Ksmc.LABEL_TASK, task.getMetadata().getName()).list().getItems();
    }

    private boolean missed(CloudService svc, Instant occurrence) throws IOException {
        return backups.list(namespace, svc.getMetadata().getName()).stream().filter(b -> !b.manual()).findFirst()
                .map(latest -> latest.created().isBefore(occurrence)).orElse(false);
    }

    private void runDue(Instant now) {
        for (Iterator<Map.Entry<String, Instant>> it = due.entrySet().iterator(); it.hasNext();) {
            if (backups.scheduledInProgress() >= MAX_CONCURRENT) {
                return;
            }
            Map.Entry<String, Instant> entry = it.next();
            CloudService svc = client.resources(CloudService.class).inNamespace(namespace).withName(entry.getKey()).get();
            if (svc == null || svc.getSpec().desiredState == CloudServiceSpec.DesiredState.Stopped) {
                it.remove(); // rien n'a changé depuis l'arrêt
                continue;
            }
            if (backups.isPending(svc)) {
                continue;
            }
            try {
                backups.request(svc, false);
                it.remove();
            } catch (BackupException | IOException | RuntimeException e) {
                Instant firstFailure = entry.getValue().equals(Instant.MAX) ? now : entry.getValue();
                entry.setValue(firstFailure);
                if (Duration.between(firstFailure, now).compareTo(RETRY) >= 0) {
                    it.remove();
                    backups.reportFailure(svc, e.getMessage());
                }
            }
        }
    }
}
