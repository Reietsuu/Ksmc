package io.ksmc.module.permissions;

import io.ksmc.wire.Wire;
import io.ksmc.wire.permissions.PermissionEntry;
import io.ksmc.wire.permissions.PermissionGroup;
import io.ksmc.wire.permissions.PermissionPlayer;
import io.ksmc.wire.permissions.PermissionResolver;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Groupes et joueurs : un fichier JSON chacun ({@code group.<nom>.json}, {@code player.<uuid>.json}), chargés en mémoire.
 * Une modification est écrite sur disque, puis appliquée en mémoire, puis signalée à {@code onChange} : les services ne
 * reçoivent jamais un droit que le module oublierait au redémarrage.
 */
final class PermissionStore {
    private static final Pattern GROUP = Pattern.compile("[a-z0-9][a-z0-9_-]{0,31}");
    private static final Pattern PERMISSION = Pattern.compile("\\*|[a-z0-9_:-]+(\\.[a-z0-9_:-]+)*(\\.\\*)?");
    private static final Pattern TASK = Pattern.compile("[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?");

    private final Path dir;
    private final LongSupplier clock;
    /** Reçoit la clé modifiée et son JSON ({@code null} : supprimée). */
    private final BiConsumer<String, String> onChange;
    private final Map<String, String> entries = new ConcurrentSkipListMap<>();

    PermissionStore(Path dir, LongSupplier clock, BiConsumer<String, String> onChange) throws IOException {
        this.dir = Files.createDirectories(dir);
        this.clock = clock;
        this.onChange = onChange;
        try (Stream<Path> files = Files.list(dir)) {
            for (Path f : files.toList()) {
                String name = f.getFileName().toString();
                if (name.endsWith(".tmp")) {
                    Files.delete(f); // écriture interrompue
                } else if (name.endsWith(".json")) {
                    entries.put(name.substring(0, name.length() - 5), Files.readString(f));
                }
            }
        }
    }

    /** Vue en lecture de toutes les entrées, telles que publiées dans le bucket ; sans copie, car relue à chaque changement. */
    Map<String, String> entries() {
        return Collections.unmodifiableMap(entries);
    }

    // ---- Lecture ---------------------------------------------------------------------------------

    synchronized List<PermissionGroup> groups() {
        return entries.entrySet().stream().filter(e -> e.getKey().startsWith(PermissionResolver.GROUP_KEY))
                .map(e -> Wire.fromJson(e.getValue(), PermissionGroup.class))
                .sorted((a, b) -> a.priority != b.priority ? Integer.compare(b.priority, a.priority) : a.name.compareTo(b.name))
                .toList();
    }

    synchronized List<PermissionPlayer> players() {
        return entries.entrySet().stream().filter(e -> e.getKey().startsWith(PermissionResolver.PLAYER_KEY))
                .map(e -> Wire.fromJson(e.getValue(), PermissionPlayer.class)).toList();
    }

    synchronized PermissionGroup group(String name) {
        String json = entries.get(PermissionResolver.GROUP_KEY + groupName(name));
        if (json == null) {
            throw new NoSuchElementException("groupe inconnu : " + name);
        }
        return Wire.fromJson(json, PermissionGroup.class);
    }

    boolean hasGroup(String name) {
        return entries.containsKey(PermissionResolver.GROUP_KEY + name);
    }

    /** Joueur enregistré, ou un joueur vide. */
    synchronized PermissionPlayer player(UUID uuid) {
        String json = entries.get(PermissionResolver.PLAYER_KEY + uuid);
        if (json != null) {
            return Wire.fromJson(json, PermissionPlayer.class);
        }
        PermissionPlayer p = new PermissionPlayer();
        p.uuid = uuid.toString();
        return p;
    }

    /** UUID du joueur enregistré sous ce nom, ou {@code null}. */
    synchronized UUID uuidOf(String name) {
        return players().stream().filter(p -> name.equalsIgnoreCase(p.name)).map(p -> UUID.fromString(p.uuid))
                .findFirst().orElse(null);
    }

    // ---- Écriture --------------------------------------------------------------------------------

    /** Crée le groupe s'il n'existe pas. */
    synchronized PermissionGroup updateGroup(String name, Consumer<PermissionGroup> change) {
        String key = PermissionResolver.GROUP_KEY + groupName(name);
        PermissionGroup g = entries.containsKey(key) ? group(name) : new PermissionGroup();
        g.name = groupName(name);
        change.accept(g);
        purge(g.permissions);
        save(key, Wire.toJson(g));
        return g;
    }

    synchronized void addParent(String name, String parent) {
        PermissionGroup g = group(name);
        PermissionGroup p = group(parent);
        if (reaches(p.name, g.name, new HashSet<>())) {
            throw new IllegalArgumentException("boucle d'héritage : " + p.name + " hérite déjà de " + g.name);
        }
        updateGroup(g.name, x -> {
            if (!x.inherits.contains(p.name)) {
                x.inherits.add(p.name);
            }
        });
    }

    private boolean reaches(String from, String target, Set<String> seen) {
        if (from.equals(target)) {
            return true;
        }
        if (!seen.add(from) || !entries.containsKey(PermissionResolver.GROUP_KEY + from)) {
            return false;
        }
        return group(from).inherits.stream().anyMatch(p -> reaches(p, target, seen));
    }

    /** Supprime le groupe et toutes ses mentions : un groupe recréé plus tard sous ce nom n'hérite d'aucun membre. */
    synchronized void deleteGroup(String name) {
        PermissionGroup g = group(name);
        for (PermissionPlayer p : players()) {
            if (p.groups.stream().anyMatch(m -> m.group.equals(g.name))) {
                updatePlayer(UUID.fromString(p.uuid), null, x -> x.groups.removeIf(m -> m.group.equals(g.name)));
            }
        }
        for (PermissionGroup other : groups()) {
            if (other.inherits.contains(g.name)) {
                updateGroup(other.name, x -> x.inherits.remove(g.name));
            }
        }
        save(PermissionResolver.GROUP_KEY + g.name, null);
    }

    /** @param name dernier nom connu, ou {@code null} pour garder le précédent */
    synchronized PermissionPlayer updatePlayer(UUID uuid, String name, Consumer<PermissionPlayer> change) {
        PermissionPlayer p = player(uuid);
        if (name != null) {
            p.name = name;
        }
        change.accept(p);
        long now = clock.getAsLong();
        p.groups.removeIf(m -> m.expiresAt > 0 && m.expiresAt <= now);
        purge(p.permissions);
        String key = PermissionResolver.PLAYER_KEY + uuid;
        if (!p.groups.isEmpty() || !p.permissions.isEmpty()) {
            save(key, Wire.toJson(p));
        } else if (entries.containsKey(key)) {
            save(key, null);
        }
        return p;
    }

    /** Ajoute l'entrée, ou remplace celle de même permission et de même task. */
    static void set(List<PermissionEntry> entries, PermissionEntry entry) {
        unset(entries, entry.permission, entry.task);
        entries.add(entry);
    }

    static boolean unset(List<PermissionEntry> entries, String permission, String task) {
        return entries.removeIf(e -> e.permission.equals(permission) && java.util.Objects.equals(e.task, task));
    }

    private void purge(List<PermissionEntry> entries) {
        long now = clock.getAsLong();
        entries.removeIf(e -> e.expiresAt > 0 && e.expiresAt <= now);
    }

    private void save(String key, String json) {
        Path file = dir.resolve(key + ".json");
        try {
            if (json == null) {
                Files.deleteIfExists(file);
                entries.remove(key);
            } else {
                Path tmp = dir.resolve(key + ".tmp");
                Files.writeString(tmp, json);
                Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                entries.put(key, json);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        onChange.accept(key, json);
    }

    // ---- Validation ------------------------------------------------------------------------------

    static String groupName(String name) {
        return valid(GROUP, name, "nom de groupe invalide (minuscules, chiffres, - et _, 32 caractères au plus)");
    }

    static String permission(String permission) {
        return valid(PERMISSION, permission, "permission invalide (ex. a.b, a.* ou *)");
    }

    /** {@code null} ou vide : partout. */
    static String task(String task) {
        return task == null || task.isBlank() ? null : valid(TASK, task, "nom de task invalide");
    }

    private static String valid(Pattern pattern, String value, String error) {
        String v = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
        if (!pattern.matcher(v).matches()) {
            throw new IllegalArgumentException(error + " : " + value);
        }
        return v;
    }

    /** Échéance pour une durée {@code 30m}, {@code 12h}, {@code 30d} ou {@code 4w} ; vide : 0 (sans limite). */
    long expiry(String duration) {
        if (duration == null || duration.isBlank()) {
            return 0;
        }
        var m = Pattern.compile("([1-9][0-9]{0,5})([mhdw])").matcher(duration.trim().toLowerCase(Locale.ROOT));
        if (!m.matches()) {
            throw new IllegalArgumentException("durée invalide (ex. 30m, 12h, 30d, 4w) : " + duration);
        }
        long unit = switch (m.group(2)) {
            case "m" -> 60_000L;
            case "h" -> 3_600_000L;
            case "d" -> 86_400_000L;
            default -> 7 * 86_400_000L;
        };
        return clock.getAsLong() + Long.parseLong(m.group(1)) * unit;
    }
}
