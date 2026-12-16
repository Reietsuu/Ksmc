package io.ksmc.module.sanctions;

import io.ksmc.wire.Wire;
import io.ksmc.wire.sanctions.Sanction;
import io.ksmc.wire.sanctions.SanctionList;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * Historique des sanctions : {@code sanctions.jsonl}, une ligne par création ou levée. La dernière ligne d'un identifiant fait
 * foi ; le fichier est compacté à l'ouverture.
 */
final class SanctionStore {
    static final String FILE = "sanctions.jsonl";

    private final Path file;
    private final LongSupplier clock;
    /** Clé du bucket à republier. */
    private final Consumer<String> changed;
    private final Map<String, Sanction> byId = new LinkedHashMap<>();
    private final Map<String, List<String>> byPlayer = new HashMap<>();
    /** Contenu voulu du bucket, lu sans verrou par la diffusion. */
    private final Map<String, String> published = new ConcurrentHashMap<>();
    private final Map<String, Sanction> active = new HashMap<>();

    SanctionStore(Path dir, LongSupplier clock, Consumer<String> changed) throws IOException {
        this.file = dir.resolve(FILE);
        this.clock = clock;
        this.changed = changed;
        Files.createDirectories(dir);
        load();
    }

    private void load() throws IOException {
        if (!Files.exists(file)) {
            return;
        }
        // Octets invalides tolérés : une ligne coupée par un arrêt brutal ne doit pas empêcher l'ouverture.
        String[] lines = new String(Files.readAllBytes(file), StandardCharsets.UTF_8).split("\n");
        boolean damaged = false;
        for (int i = 0; i < lines.length; i++) {
            Sanction s = null;
            try {
                s = Wire.fromJson(lines[i], Sanction.class);
            } catch (RuntimeException unreadable) {
                // traité ci-dessous
            }
            if (s != null && s.id != null && s.type != null && s.uuid != null) {
                index(s);
            } else if (i < lines.length - 1 && !lines[i].isBlank()) {
                damaged = true;
            }
        }
        if (damaged) {
            Files.copy(file, file.resolveSibling(FILE + ".damaged-" + clock.getAsLong()));
        }
        Path tmp = file.resolveSibling(FILE + ".tmp");
        StringBuilder all = new StringBuilder();
        byId.values().forEach(s -> all.append(Wire.toJson(s)).append('\n'));
        Files.writeString(tmp, all);
        Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }

    private void index(Sanction s) {
        if (byId.put(s.id, s) == null) {
            byPlayer.computeIfAbsent(s.uuid, u -> new ArrayList<>()).add(s.id);
        }
        String key = SanctionList.key(s.type, s.uuid);
        if (s.activeAt(clock.getAsLong())) {
            active.put(key, s);
            published.put(key, SanctionList.published(s));
        } else if (active.get(key) == null || active.get(key).id.equals(s.id)) {
            active.remove(key);
            published.remove(key);
        }
    }

    /** Écrit puis applique : une sanction non enregistrée n'est jamais diffusée. */
    private void commit(Sanction... versions) {
        StringBuilder lines = new StringBuilder();
        for (Sanction s : versions) {
            lines.append(Wire.toJson(s)).append('\n');
        }
        try (FileChannel c = FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.WRITE)) {
            long end = c.size();
            try {
                c.position(end);
                ByteBuffer data = ByteBuffer.wrap(lines.toString().getBytes(StandardCharsets.UTF_8));
                while (data.hasRemaining()) {
                    c.write(data);
                }
                c.force(true);
            } catch (IOException e) {
                c.truncate(end); // disque plein : pas de ligne coupée au milieu du fichier
                throw e;
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        for (Sanction s : versions) {
            index(s);
        }
        changed.accept(SanctionList.key(versions[0].type, versions[0].uuid));
    }

    /** Entrées du bucket, vue vivante. */
    Map<String, String> published() {
        return published;
    }

    /** @param duration millisecondes, 0 : définitif */
    synchronized Sanction add(Sanction.Type type, UUID uuid, String player, long duration, String reason, String issuer) {
        long now = clock.getAsLong();
        Sanction s = new Sanction();
        do {
            s.id = UUID.randomUUID().toString().substring(0, 8);
        } while (byId.containsKey(s.id));
        s.type = type;
        s.uuid = uuid.toString();
        s.player = player != null ? player : nameOf(s.uuid);
        s.reason = reason;
        s.issuer = issuer;
        s.createdAt = now;
        s.expiresAt = duration == 0 ? 0 : now + duration;
        // les avertissements s'ajoutent, les autres sanctions se remplacent
        Sanction previous = type == Sanction.Type.WARN ? null : current(type, s.uuid);
        if (previous == null) {
            commit(s);
        } else {
            commit(revoked(previous, issuer + " (remplacée par " + s.id + ")", now), s);
        }
        return s;
    }

    synchronized Sanction revoke(Sanction.Type type, UUID uuid, String by) {
        Sanction s = current(type, uuid.toString());
        if (s == null) {
            throw new NoSuchElementException(switch (type) {
                case BAN -> "ce joueur n'est pas banni";
                case MUTE -> "ce joueur n'est pas mute";
                case WARN -> "ce joueur n'a pas d'avertissement en cours";
            });
        }
        Sanction r = revoked(s, by, clock.getAsLong());
        commit(r);
        if (type == Sanction.Type.WARN) {
            // l'avertissement précédent redevient celui que voient les proxies
            warnings(uuid).stream().findFirst().ifPresent(previous -> {
                index(previous);
                changed.accept(SanctionList.key(type, previous.uuid));
            });
        }
        return r;
    }

    /** Avertissements en cours, les plus récents d'abord. */
    synchronized List<Sanction> warnings(UUID uuid) {
        return list(uuid, true, Integer.MAX_VALUE).stream().filter(s -> s.type == Sanction.Type.WARN).toList();
    }

    private static Sanction revoked(Sanction s, String by, long now) {
        Sanction r = Wire.fromJson(Wire.toJson(s), Sanction.class);
        r.revokedAt = now;
        r.revokedBy = by;
        return r;
    }

    private Sanction current(Sanction.Type type, String uuid) {
        Sanction s = active.get(SanctionList.key(type, uuid));
        return s != null && s.activeAt(clock.getAsLong()) ? s : null;
    }

    /** Retire du bucket les sanctions arrivées à terme ; les bridges ne les appliquent déjà plus. */
    void expire() {
        List<String> ended = new ArrayList<>();
        synchronized (this) {
            long now = clock.getAsLong();
            active.entrySet().removeIf(e -> !e.getValue().activeAt(now) && ended.add(e.getKey()));
            ended.forEach(published::remove);
        }
        ended.forEach(changed);
    }

    /** Plus récentes d'abord. @param uuid filtre, ou {@code null} */
    synchronized List<Sanction> list(UUID uuid, boolean activeOnly, int limit) {
        long now = clock.getAsLong();
        List<Sanction> all = new ArrayList<>();
        if (uuid != null) {
            byPlayer.getOrDefault(uuid.toString(), List.of()).forEach(id -> all.add(byId.get(id)));
        } else {
            all.addAll(byId.values());
        }
        return all.stream().filter(s -> !activeOnly || s.activeAt(now))
                .sorted((a, b) -> Long.compare(b.createdAt, a.createdAt)).limit(limit).toList();
    }

    /** Joueur déjà sanctionné sous ce nom, ou {@code null}. */
    synchronized UUID uuidOf(String name) {
        return byId.values().stream().filter(s -> name.equalsIgnoreCase(s.player))
                .reduce((a, b) -> b.createdAt >= a.createdAt ? b : a).map(s -> UUID.fromString(s.uuid)).orElse(null);
    }

    private String nameOf(String uuid) {
        List<String> ids = byPlayer.getOrDefault(uuid, List.of());
        return ids.isEmpty() ? null : byId.get(ids.getLast()).player;
    }
}
