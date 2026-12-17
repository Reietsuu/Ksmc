package io.ksmc.module.permissions;

import io.ksmc.wire.permissions.PermissionEntry;
import io.ksmc.wire.permissions.PermissionPlayer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Import depuis un autre système de permissions : tout est lu, puis fusionné avec l'existant sans rien supprimer. Ce qui n'a pas
 * d'équivalent est ignoré et signalé, jamais élargi.
 */
abstract class PermissionImport {
    private static final int EXAMPLES = 5;

    /** Compte rendu ; {@code preview} : rien n'a été écrit. */
    record Report(boolean preview, int groups, int players, int permissions, List<Ignored> ignored, List<String> warnings) {
    }

    record Ignored(String reason, int count, List<String> examples) {
    }

    static final class Group {
        boolean isDefault;
        int priority;
        String prefix;
        String suffix;
        int prefixWeight = Integer.MIN_VALUE;
        int suffixWeight = Integer.MIN_VALUE;
        final List<String> parents = new ArrayList<>();
        final List<PermissionEntry> permissions = new ArrayList<>();
    }

    static final class Player {
        String name;
        final List<PermissionPlayer.Membership> groups = new ArrayList<>();
        final List<PermissionEntry> permissions = new ArrayList<>();
    }

    final PermissionStore store;
    final long now;
    final Map<String, Group> groups = new TreeMap<>();
    final Map<UUID, Player> players = new LinkedHashMap<>();
    final Map<String, List<String>> ignored = new LinkedHashMap<>();
    final List<String> warnings = new ArrayList<>();

    PermissionImport(PermissionStore store, long now) {
        this.store = store;
        this.now = now;
    }

    /** Entre groupes, Ksmc ne regarde que la priorité. */
    void checkPriorities() {
        groups.forEach((name, g) -> g.parents.forEach(parent -> {
            if (groups.containsKey(parent) && groups.get(parent).priority >= g.priority) {
                warnings.add("le groupe " + parent + " (priorité " + groups.get(parent).priority + ") l'emporte sur " + name
                        + " (priorité " + g.priority + ") qui en hérite : vérifier les priorités");
            }
        }));
    }

    String groupName(String name) {
        try {
            return PermissionStore.groupName(name);
        } catch (IllegalArgumentException invalid) {
            ignore("nom de groupe non pris en charge (groupe entier ignoré)", name);
            return null;
        }
    }

    void ignore(String reason, String example) {
        ignored.computeIfAbsent(reason, r -> new ArrayList<>()).add(example);
    }

    // ---- Écriture --------------------------------------------------------------------------------

    void write() {
        groups.forEach((name, g) -> store.updateGroup(name, x -> {
            x.priority = g.priority;
            x.prefix = g.prefix == null ? x.prefix : g.prefix;
            x.suffix = g.suffix == null ? x.suffix : g.suffix;
            x.isDefault |= g.isDefault;
            g.permissions.forEach(p -> PermissionStore.set(x.permissions, p));
        }));
        groups.forEach((name, g) -> g.parents.forEach(parent -> {
            try {
                store.addParent(name, parent);
            } catch (IllegalArgumentException loop) {
                ignore("héritage en boucle", name + " : " + parent);
            }
        }));
        players.forEach((uuid, p) -> store.updatePlayer(uuid, p.name, x -> {
            for (PermissionPlayer.Membership m : p.groups) {
                x.groups.removeIf(old -> old.group.equals(m.group));
                x.groups.add(m);
            }
            p.permissions.forEach(e -> PermissionStore.set(x.permissions, e));
        }));
    }

    Report report(boolean preview) {
        int permissions = groups.values().stream().mapToInt(g -> g.permissions.size()).sum()
                + players.values().stream().mapToInt(p -> p.permissions.size()).sum();
        return new Report(preview, groups.size(), players.size(), permissions, ignored.entrySet().stream()
                .map(e -> new Ignored(e.getKey(), e.getValue().size(), e.getValue().stream().limit(EXAMPLES).toList())).toList(),
                warnings);
    }
}
