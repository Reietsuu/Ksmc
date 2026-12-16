package io.ksmc.module.sanctions;

import io.ksmc.wire.Wire;
import io.ksmc.wire.sanctions.Report;
import io.ksmc.wire.sanctions.SanctionList;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/** Signalements, les plus anciens d'abord : {@code reports.json}. Les plus vieux signalements traités sont oubliés au-delà de la limite. */
final class ReportStore {
    static final String FILE = "reports.json";
    static final long COOLDOWN_MS = 30_000;
    private static final int MAX_OPEN = 500;
    private static final int MAX_CLOSED = 500;

    private final Path file;
    private final LongSupplier clock;
    private final Map<String, String> published;
    private final Consumer<String> changed;
    private List<Report> reports = new ArrayList<>();

    /** @param published contenu voulu du bucket, complété ici des signalements à traiter */
    ReportStore(Path dir, LongSupplier clock, Map<String, String> published, Consumer<String> changed) throws IOException {
        this.file = dir.resolve(FILE);
        this.clock = clock;
        this.published = published;
        this.changed = changed;
        if (Files.exists(file)) {
            reports.addAll(Arrays.asList(Wire.fromJson(Files.readString(file), Report[].class)));
        }
        reports.stream().filter(r -> r.closedAt == 0).forEach(r -> published.put(key(r), SanctionList.published(r)));
    }

    private static String key(Report r) {
        return SanctionList.REPORT_KEY + r.id;
    }

    synchronized Report add(String uuid, String player, String reporterUuid, String reporter, String server, String reason) {
        long now = clock.getAsLong();
        for (Report r : reports) {
            if (reporterUuid.equals(r.reporterUuid) && now - r.createdAt < COOLDOWN_MS) {
                throw new IllegalArgumentException("Attends un peu avant un nouveau signalement.");
            }
            if (reporterUuid.equals(r.reporterUuid) && uuid.equals(r.uuid) && r.closedAt == 0) {
                throw new IllegalArgumentException("Tu as déjà signalé ce joueur : l'équipe va s'en occuper.");
            }
        }
        if (reports.stream().filter(r -> r.closedAt == 0).count() >= MAX_OPEN) {
            throw new IllegalArgumentException("Trop de signalements en attente, réessaie plus tard.");
        }
        Report r = new Report();
        r.id = UUID.randomUUID().toString().substring(0, 8);
        r.uuid = uuid;
        r.player = player;
        r.reporterUuid = reporterUuid;
        r.reporter = reporter;
        r.server = server;
        r.reason = reason;
        r.createdAt = now;
        List<Report> next = new ArrayList<>(reports);
        next.add(r);
        save(next);
        published.put(key(r), SanctionList.published(r));
        changed.accept(key(r));
        return r;
    }

    synchronized Report close(String id, String by) {
        Report open = reports.stream().filter(r -> r.id.equals(id) && r.closedAt == 0).findFirst()
                .orElseThrow(() -> new NoSuchElementException("aucun signalement à traiter : " + id));
        Report closed = Wire.fromJson(Wire.toJson(open), Report.class);
        closed.closedAt = clock.getAsLong();
        closed.closedBy = by;
        List<Report> next = new ArrayList<>(reports);
        next.set(next.indexOf(open), closed);
        long extra = next.stream().filter(r -> r.closedAt != 0).count() - MAX_CLOSED;
        for (int i = 0; extra > 0; ) {
            if (next.get(i).closedAt != 0) {
                next.remove(i);
                extra--;
            } else {
                i++;
            }
        }
        save(next);
        published.remove(key(closed));
        changed.accept(key(closed));
        return closed;
    }

    /** Écrit puis applique : un signalement confirmé au joueur n'est jamais perdu. */
    private void save(List<Report> next) {
        Path tmp = file.resolveSibling(FILE + ".tmp");
        try {
            Files.writeString(tmp, Wire.toJson(next));
            Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        reports = next;
    }

    /** Plus récents d'abord. */
    synchronized List<Report> list(boolean openOnly) {
        return reports.reversed().stream().filter(r -> !openOnly || r.closedAt == 0).toList();
    }
}
