package io.ksmc.wire.permissions;

import io.ksmc.wire.Wire;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Calcul des permissions vu d'une task. Les entrées du joueur, puis ses groupes par priorité décroissante : la première
 * source qui se prononce décide. Dans une source, la permission la plus précise gagne, puis la portée task, puis le refus.
 * Utilisable depuis plusieurs threads ; les réponses sont précalculées par joueur.
 */
public final class PermissionResolver {
    /** Bucket KV des permissions, écrit par le seul controller. */
    public static final String BUCKET = "permissions";
    public static final String GROUP_KEY = "group.";
    public static final String PLAYER_KEY = "player.";

    public interface Clock {
        long millis();
    }

    /** Réponse et son origine. */
    public static final class Decision {
        public final boolean value;
        /** Groupe à l'origine de la réponse, ou {@code null} : permission propre au joueur. */
        public final String group;
        /** Entrée qui correspond (ex. {@code essentials.*}). */
        public final String matched;

        Decision(boolean value, String group, String matched) {
            this.value = value;
            this.group = group;
            this.matched = matched;
        }
    }

    private static final class Source {
        final String group;
        final Map<String, PermissionEntry> entries = new HashMap<String, PermissionEntry>();

        Source(String group) {
            this.group = group;
        }

        Decision find(String permission) {
            PermissionEntry e = entries.get(permission);
            for (int dot = permission.lastIndexOf('.'); e == null && dot > 0; dot = permission.lastIndexOf('.', dot - 1)) {
                e = entries.get(permission.substring(0, dot) + ".*");
            }
            if (e == null) {
                e = entries.get("*");
            }
            return e == null ? null : new Decision(e.value, group, e.permission);
        }
    }

    private static final class Compiled {
        final long version;
        long validUntil = Long.MAX_VALUE;
        final List<Source> sources = new ArrayList<Source>();
        final List<PermissionGroup> groups = new ArrayList<PermissionGroup>();

        Compiled(long version) {
            this.version = version;
        }

        boolean active(long expiresAt, long now) {
            if (expiresAt <= 0) {
                return true;
            }
            if (expiresAt <= now) {
                return false;
            }
            validUntil = Math.min(validUntil, expiresAt);
            return true;
        }
    }

    private final String task;
    private final Clock clock;
    private final Map<String, PermissionGroup> groups = new ConcurrentHashMap<String, PermissionGroup>();
    private final Map<String, PermissionPlayer> players = new ConcurrentHashMap<String, PermissionPlayer>();
    private final Map<String, Compiled> compiled = new ConcurrentHashMap<String, Compiled>();
    private final java.util.concurrent.atomic.AtomicLong version = new java.util.concurrent.atomic.AtomicLong();

    /** @param task task dont les permissions limitées s'appliquent, ou {@code null} : aucune */
    public PermissionResolver(String task, Clock clock) {
        this.task = task;
        this.clock = clock;
    }

    /** Applique une entrée du bucket ; {@code json == null} : supprimée. Les clés inconnues sont ignorées. */
    public void apply(String key, String json) {
        if (key.startsWith(GROUP_KEY)) {
            String name = key.substring(GROUP_KEY.length());
            PermissionGroup g = json == null ? null : Wire.fromJson(json, PermissionGroup.class);
            if (g == null) {
                groups.remove(name);
            } else {
                g.name = name;
                groups.put(name, g);
            }
        } else if (key.startsWith(PLAYER_KEY)) {
            String uuid = key.substring(PLAYER_KEY.length());
            PermissionPlayer p = json == null ? null : Wire.fromJson(json, PermissionPlayer.class);
            if (p == null) {
                players.remove(uuid);
                compiled.remove(uuid);
            } else {
                p.uuid = uuid;
                players.put(uuid, p);
            }
        } else {
            return;
        }
        version.incrementAndGet();
    }

    /** Faux tant qu'aucun groupe ni joueur n'est connu : la plateforme garde alors son comportement. */
    public boolean isEmpty() {
        return groups.isEmpty() && players.isEmpty();
    }

    /** Réponse pour une permission, ou {@code null} si ni le joueur ni ses groupes ne se prononcent. */
    public Decision check(String uuid, String permission) {
        if (permission == null || permission.isEmpty() || isEmpty()) {
            return null;
        }
        String wanted = permission.toLowerCase(Locale.ROOT);
        for (Source s : compiled(uuid).sources) {
            Decision d = s.find(wanted);
            if (d != null) {
                return d;
            }
        }
        return null;
    }

    /** Réponse pour un groupe seul (héritage et groupe par défaut compris), ou {@code null}. */
    public Decision checkGroup(String group, String permission) {
        PermissionGroup g = group(group);
        if (g == null || permission == null || permission.isEmpty()) {
            return null;
        }
        PermissionPlayer member = new PermissionPlayer();
        member.groups.add(new PermissionPlayer.Membership(g.name, 0));
        for (Source s : compile(member).sources) {
            Decision d = s.find(permission.toLowerCase(Locale.ROOT));
            if (d != null) {
                return d;
            }
        }
        return null;
    }

    /** Groupe de ce nom (casse ignorée), ou {@code null}. */
    public PermissionGroup group(String name) {
        for (PermissionGroup g : groups.values()) {
            if (g.name.equalsIgnoreCase(name)) {
                return g;
            }
        }
        return null;
    }

    public List<String> groupNames() {
        return new ArrayList<String>(new java.util.TreeSet<String>(groups.keySet()));
    }

    /** Groupes du joueur (directs, hérités et par défaut), par priorité décroissante. */
    public List<PermissionGroup> groupsOf(String uuid) {
        return isEmpty() ? Collections.<PermissionGroup>emptyList()
                : Collections.unmodifiableList(compiled(uuid).groups);
    }

    /** Préfixe du groupe de plus haute priorité qui en définit un, ou chaîne vide. */
    public String prefix(String uuid) {
        for (PermissionGroup g : groupsOf(uuid)) {
            if (g.prefix != null && !g.prefix.isEmpty()) {
                return g.prefix;
            }
        }
        return "";
    }

    /** Suffixe du groupe de plus haute priorité qui en définit un, ou chaîne vide. */
    public String suffix(String uuid) {
        for (PermissionGroup g : groupsOf(uuid)) {
            if (g.suffix != null && !g.suffix.isEmpty()) {
                return g.suffix;
            }
        }
        return "";
    }

    private Compiled compiled(String uuid) {
        // Les joueurs sans données partagent une entrée : le cache ne grandit pas avec les visiteurs.
        String key = players.containsKey(uuid) ? uuid : "";
        Compiled c = compiled.get(key);
        if (c == null || c.version != version.get() || c.validUntil <= clock.millis()) {
            c = compile(players.get(uuid));
            compiled.put(key, c);
        }
        return c;
    }

    private Compiled compile(PermissionPlayer player) {
        Compiled c = new Compiled(version.get());
        long now = clock.millis();
        Map<String, PermissionGroup> reached = new LinkedHashMap<String, PermissionGroup>();
        if (player != null) {
            c.sources.add(source(null, player.permissions, c, now));
            if (player.groups != null) {
                for (PermissionPlayer.Membership m : player.groups) {
                    if (c.active(m.expiresAt, now)) {
                        reach(m.group, reached);
                    }
                }
            }
        }
        for (PermissionGroup g : groups.values()) {
            if (g.isDefault) {
                reach(g.name, reached);
            }
        }
        c.groups.addAll(reached.values());
        Collections.sort(c.groups, new Comparator<PermissionGroup>() {
            public int compare(PermissionGroup a, PermissionGroup b) {
                return a.priority != b.priority ? Integer.compare(b.priority, a.priority) : a.name.compareTo(b.name);
            }
        });
        for (PermissionGroup g : c.groups) {
            c.sources.add(source(g.name, g.permissions, c, now));
        }
        return c;
    }

    private void reach(String name, Map<String, PermissionGroup> reached) {
        PermissionGroup g = name == null ? null : groups.get(name);
        if (g == null || reached.containsKey(name)) {
            return;
        }
        reached.put(name, g);
        if (g.inherits != null) {
            for (String parent : g.inherits) {
                reach(parent, reached);
            }
        }
    }

    private Source source(String group, Collection<PermissionEntry> entries, Compiled c, long now) {
        Source s = new Source(group);
        if (entries == null) {
            return s;
        }
        for (PermissionEntry e : entries) {
            if (e.permission == null || e.task != null && !e.task.equals(task) || !c.active(e.expiresAt, now)) {
                continue;
            }
            PermissionEntry other = s.entries.get(e.permission);
            boolean sameScope = other != null && (e.task == null) == (other.task == null);
            boolean wins = other == null || (sameScope ? !e.value : e.task != null);
            if (wins) {
                s.entries.put(e.permission, e);
            }
        }
        return s;
    }
}
