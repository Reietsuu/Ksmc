package io.ksmc.controller.backup;

import io.ksmc.controller.task.ScheduleScalingStrategy;
import java.io.IOException;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Lance les sauvegardes du réseau à l'heure prévue ({@code backups.network} du chart). */
public final class NetworkBackupScheduler implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger(NetworkBackupScheduler.class);
    static final Duration RETRY = Duration.ofMinutes(15);

    private final NetworkBackups backups;
    private final String schedule;
    private final String timeZone;
    private final int keep;
    private final Clock clock;
    private final Instant started;
    private Instant attempted = Instant.MIN;
    private Thread thread;

    public NetworkBackupScheduler(NetworkBackups backups, Map<String, String> env, Clock clock) {
        this.backups = backups;
        this.schedule = env.getOrDefault("KSMC_NETWORK_BACKUP_SCHEDULE", "").trim();
        this.timeZone = env.getOrDefault("KSMC_NETWORK_BACKUP_TIMEZONE", "UTC");
        this.keep = Math.max(1, Integer.parseInt(env.getOrDefault("KSMC_NETWORK_BACKUP_KEEP", "7")));
        this.clock = clock;
        this.started = clock.instant();
    }

    public NetworkBackupScheduler start() {
        if (schedule.isEmpty()) {
            return this;
        }
        try {
            ScheduleScalingStrategy.lastExecution(schedule, timeZone, clock.instant());
        } catch (IllegalArgumentException | DateTimeException e) {
            LOG.error("Sauvegardes du réseau désactivées, planification invalide ({} {}) : {}", schedule, timeZone, e.getMessage());
            return this;
        }
        thread = Thread.ofVirtual().name("ksmc-network-backups").start(() -> {
            while (!Thread.currentThread().isInterrupted()) {
                try {
                    Thread.sleep(Duration.ofSeconds(30));
                    tick();
                } catch (InterruptedException e) {
                    return;
                } catch (BackupException | IOException | RuntimeException e) {
                    LOG.warn("Sauvegarde du réseau : {}", e.toString());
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

    /** Une occurrence manquée (controller arrêté) est rattrapée s'il existe déjà une sauvegarde planifiée. */
    void tick() throws BackupException, IOException {
        Instant now = clock.instant();
        Optional<Instant> due = ScheduleScalingStrategy.lastExecution(schedule, timeZone, now);
        Instant latest = backups.list().stream().filter(b -> !b.manual()).findFirst().map(BackupManager.Info::created).orElse(started);
        if (due.isEmpty() || !due.get().isAfter(latest) || now.isBefore(attempted.equals(Instant.MIN) ? now : attempted.plus(RETRY))) {
            return;
        }
        backups.create(false, keep);
        attempted = now; // non réussie : nouvel essai après RETRY
    }
}
