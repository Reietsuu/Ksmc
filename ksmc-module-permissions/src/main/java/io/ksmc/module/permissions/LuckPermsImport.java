package io.ksmc.module.permissions;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import io.ksmc.wire.Wire;
import io.ksmc.wire.permissions.PermissionEntry;
import io.ksmc.wire.permissions.PermissionPlayer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Import d'un fichier {@code /lp export} (décompressé). Fusionne avec l'existant, ne supprime rien. Ce qui n'a pas d'équivalent
 * (droit limité à un monde, métadonnées…) est ignoré et signalé, jamais élargi.
 */
final class LuckPermsImport {
    private static final String DEFAULT = "default";
    private static final int EXAMPLES = 5;

    /** Compte rendu ; {@code preview} : rien n'a été écrit. */
    record Report(boolean preview, int groups, int players, int permissions, List<Ignored> ignored, List<String> warnings) {
    }

    record Ignored(String reason, int count, List<String> examples) {
    }

    private static final class Group {
        int priority;
        String prefix;
        String suffix;
        int prefixWeight = Integer.MIN_VALUE;
        int suffixWeight = Integer.MIN_VALUE;
        final List<String> parents = new ArrayList<>();
        final List<PermissionEntry> permissions = new ArrayList<>();
    }

    private static final class Player {
        String name;
        final List<PermissionPlayer.Membership> groups = new ArrayList<>();
        final List<PermissionEntry> permissions = new ArrayList<>();
    }

    /** Nœud LuckPerms : clé, valeur, échéance (epoch ms, 0 : aucune), tasks ({@code null} seul : partout). */
    private record Node(String key, boolean value, long expiresAt, List<String> tasks) {
        boolean everywhere() {
            return tasks.size() == 1 && tasks.get(0) == null;
        }
    }

    private final PermissionStore store;
    private final long now;
    private final Map<String, Group> groups = new TreeMap<>();
    private final Map<UUID, Player> players = new LinkedHashMap<>();
    private final Map<String, List<String>> ignored = new LinkedHashMap<>();
    private final List<String> warnings = new ArrayList<>();

    private LuckPermsImport(PermissionStore store, long now) {
        this.store = store;
        this.now = now;
    }

    static Report run(PermissionStore store, String json, long now, boolean preview) {
        LuckPermsImport i = new LuckPermsImport(store, now);
        try {
            i.read(Wire.fromJson(json, JsonObject.class));
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("fichier illisible : export LuckPerms (/lp export) attendu");
        }
        // Tout est lu et converti avant la première écriture.
        if (!preview) {
            i.write();
        }
        return i.report(preview);
    }

    // ---- Lecture ---------------------------------------------------------------------------------

    private void read(JsonObject root) {
        if (root == null || (!root.has("groups") && !root.has("users"))) {
            throw new JsonParseException("ni groups ni users");
        }
        JsonObject lpGroups = object(root, "groups");
        for (String name : lpGroups.keySet()) {
            String valid = groupName(name);
            if (valid != null) {
                groups.put(valid, new Group());
            }
        }
        lpGroups.entrySet().forEach(e -> {
            Group g = groups.get(e.getKey().toLowerCase(Locale.ROOT));
            if (g != null) {
                nodes(e.getValue(), "groupe " + e.getKey()).forEach(n -> groupNode(e.getKey(), g, n));
            }
        });
        object(root, "users").entrySet().forEach(e -> {
            Player p = new Player();
            JsonElement name = e.getValue().getAsJsonObject().get("username");
            p.name = name == null || name.isJsonNull() ? null : name.getAsString();
            String who = "joueur " + (p.name == null ? e.getKey() : p.name);
            UUID uuid;
            try {
                uuid = UUID.fromString(e.getKey());
            } catch (IllegalArgumentException invalid) {
                ignore("UUID de joueur invalide", who);
                return;
            }
            nodes(e.getValue(), who).forEach(n -> playerNode(who, p, n));
            if (!p.groups.isEmpty() || !p.permissions.isEmpty()) {
                players.put(uuid, p);
            }
        });
        object(root, "tracks").keySet().forEach(t -> ignore("parcours de promotion (tracks)", t));
        groups.forEach((name, g) -> g.parents.forEach(parent -> {
            if (groups.get(parent).priority >= g.priority) {
                warnings.add("le groupe " + parent + " (priorité " + groups.get(parent).priority + ") l'emporte sur " + name
                        + " (priorité " + g.priority + ") qui en hérite : vérifier les priorités");
            }
        }));
    }

    private static JsonObject object(JsonObject root, String name) {
        return root.has(name) ? root.getAsJsonObject(name) : new JsonObject();
    }

    private List<Node> nodes(JsonElement holder, String owner) {
        List<Node> out = new ArrayList<>();
        JsonArray nodes = holder.getAsJsonObject().getAsJsonArray("nodes");
        if (nodes == null) {
            return out;
        }
        for (JsonElement element : nodes) {
            JsonObject n = element.getAsJsonObject();
            String key = n.get("key").getAsString();
            long expiresAt = n.has("expiry") ? Math.multiplyExact(n.get("expiry").getAsLong(), 1000L) : 0;
            if (n.has("expiry") && expiresAt <= now) {
                continue;
            }
            List<String> tasks = tasks(n, key, owner);
            if (tasks != null) {
                out.add(new Node(key, !n.has("value") || n.get("value").getAsBoolean(), expiresAt, tasks));
            }
        }
        return out;
    }

    /** Tasks du contexte {@code server} ; {@code null} : contexte sans équivalent, le nœud entier est ignoré. */
    private List<String> tasks(JsonObject node, String key, String owner) {
        List<String> tasks = new ArrayList<>();
        for (Map.Entry<String, JsonElement> c : object(node, "context").entrySet()) {
            if (!c.getKey().equals("server")) {
                ignore("limité par « " + c.getKey() + " », sans équivalent", owner + " : " + key);
                return null;
            }
            Iterable<JsonElement> values = c.getValue().isJsonArray() ? c.getValue().getAsJsonArray() : List.of(c.getValue());
            for (JsonElement v : values) {
                String server = v.getAsString();
                if (server.equalsIgnoreCase("global")) {
                    tasks.clear();
                    tasks.add(null);
                    return tasks;
                }
                try {
                    tasks.add(PermissionStore.task(server));
                } catch (IllegalArgumentException invalid) {
                    ignore("nom de serveur qui ne peut pas être une task", owner + " : " + key + " sur " + server);
                    return null;
                }
                String warning = "serveur LuckPerms « " + server + " » traité comme la task du même nom";
                if (!warnings.contains(warning)) {
                    warnings.add(warning);
                }
            }
        }
        if (tasks.isEmpty()) {
            tasks.add(null);
        }
        return tasks;
    }

    private void groupNode(String name, Group g, Node n) {
        String owner = "groupe " + name;
        String[] part = n.key.split("\\.", 2);
        String kind = part.length == 2 ? part[0].toLowerCase(Locale.ROOT) : "";
        switch (kind) {
            case "group" -> {
                String parent = membership(owner, n);
                if (parent != null && n.expiresAt > 0) {
                    ignore("héritage de groupe limité dans le temps", owner + " : " + parent);
                } else if (parent != null && !g.parents.contains(parent)) {
                    g.parents.add(parent);
                }
            }
            case "weight" -> {
                try {
                    g.priority = Integer.parseInt(part[1]);
                } catch (NumberFormatException e) {
                    permission(owner, g.permissions, n);
                }
            }
            case "prefix", "suffix" -> decoration(owner, g, n, kind.equals("prefix"));
            default -> permission(owner, g.permissions, n);
        }
    }

    private void playerNode(String owner, Player p, Node n) {
        if (n.key.toLowerCase(Locale.ROOT).startsWith("group.")) {
            String group = membership(owner, n);
            // Le groupe par défaut est celui de tous les joueurs : inutile d'enregistrer chacun d'eux.
            if (group != null && !group.equals(DEFAULT) && p.groups.stream().noneMatch(m -> m.group.equals(group))) {
                p.groups.add(new PermissionPlayer.Membership(group, n.expiresAt));
            }
        } else if (n.key.toLowerCase(Locale.ROOT).matches("(prefix|suffix)\\..*")) {
            ignore("préfixe ou suffixe propre à un joueur", owner);
        } else {
            permission(owner, p.permissions, n);
        }
    }

    /** Groupe désigné par un nœud {@code group.<nom>}, ou {@code null} s'il est ignoré. */
    private String membership(String owner, Node n) {
        String group = n.key.substring("group.".length()).toLowerCase(Locale.ROOT);
        String what = owner + " : " + group;
        if (!n.value) {
            ignore("exclusion d'un groupe", what);
        } else if (!n.everywhere()) {
            ignore("appartenance à un groupe limitée à un serveur", what);
        } else if (!groups.containsKey(group) && !store.hasGroup(group)) {
            ignore("groupe absent de l'export", what);
        } else {
            return group;
        }
        return null;
    }

    /** {@code prefix.<poids>.<texte>} : le poids le plus fort est gardé, comme dans LuckPerms. */
    private void decoration(String owner, Group g, Node n, boolean prefix) {
        String[] part = n.key.split("\\.", 3);
        int weight;
        try {
            weight = Integer.parseInt(part[1]);
        } catch (NumberFormatException e) {
            permission(owner, g.permissions, n);
            return;
        }
        if (part.length < 3 || !n.value || !n.everywhere() || n.expiresAt > 0) {
            ignore("préfixe ou suffixe limité à un serveur ou dans le temps", owner + " : " + n.key);
            return;
        }
        String text = part[2].replaceAll("\\\\(.)", "$1");
        if (prefix && weight > g.prefixWeight) {
            g.prefix = text;
            g.prefixWeight = weight;
        } else if (!prefix && weight > g.suffixWeight) {
            g.suffix = text;
            g.suffixWeight = weight;
        }
    }

    private void permission(String owner, List<PermissionEntry> entries, Node n) {
        if (n.key.toLowerCase(Locale.ROOT).matches("(meta|displayname)\\..*")) {
            ignore("métadonnées (meta, displayname)", owner + " : " + n.key);
            return;
        }
        String permission;
        try {
            permission = PermissionStore.permission(n.key);
        } catch (IllegalArgumentException invalid) {
            ignore("permission dont la forme n'est pas prise en charge (regex, listes…)", owner + " : " + n.key);
            return;
        }
        n.tasks.forEach(task -> PermissionStore.set(entries, new PermissionEntry(permission, n.value, task, n.expiresAt)));
    }

    private String groupName(String name) {
        try {
            return PermissionStore.groupName(name);
        } catch (IllegalArgumentException invalid) {
            ignore("nom de groupe non pris en charge (groupe entier ignoré)", name);
            return null;
        }
    }

    private void ignore(String reason, String example) {
        ignored.computeIfAbsent(reason, r -> new ArrayList<>()).add(example);
    }

    // ---- Écriture --------------------------------------------------------------------------------

    private void write() {
        groups.forEach((name, g) -> store.updateGroup(name, x -> {
            x.priority = g.priority;
            x.prefix = g.prefix == null ? x.prefix : g.prefix;
            x.suffix = g.suffix == null ? x.suffix : g.suffix;
            x.isDefault |= name.equals(DEFAULT);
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

    private Report report(boolean preview) {
        int permissions = groups.values().stream().mapToInt(g -> g.permissions.size()).sum()
                + players.values().stream().mapToInt(p -> p.permissions.size()).sum();
        return new Report(preview, groups.size(), players.size(), permissions, ignored.entrySet().stream()
                .map(e -> new Ignored(e.getKey(), e.getValue().size(), e.getValue().stream().limit(EXAMPLES).toList())).toList(),
                warnings);
    }
}
