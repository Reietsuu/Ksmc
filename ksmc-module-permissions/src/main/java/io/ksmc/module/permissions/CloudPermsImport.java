package io.ksmc.module.permissions;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonStreamParser;
import io.ksmc.wire.permissions.PermissionEntry;
import io.ksmc.wire.permissions.PermissionPlayer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Import des permissions de CloudNet 3 et 4 : le fichier {@code permissions.json} (groupes), ou un export de la table
 * {@code cloudnet_permission_users} (joueurs). Les joueurs sont cherchés où qu'ils soient dans le JSON, même en texte dans une colonne : la
 * forme du fichier dépend de l'outil qui a lu la base. Les mots de passe qu'il contient ne sont pas lus.
 */
final class CloudPermsImport extends PermissionImport {
    private static final int MAX_DEPTH = 8;
    /** Valeurs par défaut de CloudNet, sans intérêt dans un compte rendu. */
    private static final String PLAIN = "&7";
    private boolean denials;

    private CloudPermsImport(PermissionStore store, long now) {
        super(store, now);
    }

    static Report run(PermissionStore store, String text, long now, boolean preview) {
        CloudPermsImport i = new CloudPermsImport(store, now);
        try {
            i.read(text);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("fichier illisible : permissions.json de CloudNet ou export de la table "
                    + "cloudnet_permission_users attendu");
        }
        if (!preview) {
            i.write();
        }
        return i.report(preview);
    }

    private void read(String text) {
        // plusieurs documents à la suite : un joueur par ligne
        List<JsonObject> users = new ArrayList<>();
        List<JsonObject> cloudGroups = new ArrayList<>();
        JsonStreamParser documents = new JsonStreamParser(text);
        while (documents.hasNext()) {
            JsonElement document = documents.next();
            if (document.isJsonObject() && document.getAsJsonObject().has("groups") && !document.getAsJsonObject().has("uniqueId")) {
                document.getAsJsonObject().getAsJsonArray("groups").forEach(g -> cloudGroups.add(g.getAsJsonObject()));
                document.getAsJsonObject().remove("groups");
            }
            findUsers(document, users, 0);
        }
        if (users.isEmpty() && cloudGroups.isEmpty()) {
            throw new JsonParseException("ni groupes ni joueurs");
        }
        // tous les noms d'abord : un groupe peut hériter d'un suivant
        for (JsonObject g : cloudGroups) {
            String name = groupName(text(g, "name"));
            if (name != null) {
                groups.put(name, new Group());
            }
        }
        cloudGroups.forEach(this::group);
        users.forEach(this::user);
        checkPriorities();
        groups.forEach((name, g) -> {
            if (g.isDefault && !g.permissions.isEmpty()) {
                warnings.add("le groupe par défaut " + name + " vaut pour tous les joueurs ; dans CloudNet, seulement pour ceux sans groupe");
            }
        });
        if (denials) {
            warnings.add("interdictions importées : dans Ksmc, l'entrée la plus précise l'emporte, pas celle de plus forte « potency »");
        }
    }

    private static void findUsers(JsonElement e, List<JsonObject> out, int depth) {
        if (depth > MAX_DEPTH) {
            return;
        }
        if (e.isJsonArray()) {
            e.getAsJsonArray().forEach(x -> findUsers(x, out, depth + 1));
        } else if (e.isJsonObject() && e.getAsJsonObject().has("uniqueId")) {
            out.add(e.getAsJsonObject());
        } else if (e.isJsonObject()) {
            e.getAsJsonObject().entrySet().forEach(x -> findUsers(x.getValue(), out, depth + 1));
        } else if (e.isJsonPrimitive() && e.getAsString().startsWith("{") && e.getAsString().contains("\"uniqueId\"")) {
            findUsers(com.google.gson.JsonParser.parseString(e.getAsString()), out, depth + 1);
        }
    }

    private void group(JsonObject o) {
        Group g = groups.get(String.valueOf(text(o, "name")).trim().toLowerCase(Locale.ROOT));
        if (g == null) {
            return;
        }
        String owner = "groupe " + text(o, "name");
        g.priority = (int) number(o, "potency");
        g.prefix = text(o, "prefix");
        g.suffix = text(o, "suffix");
        g.isDefault = o.has("defaultGroup") && o.get("defaultGroup").getAsBoolean();
        for (String field : new String[] {"color", "display"}) {
            String value = text(o, field);
            if (value != null && !value.isEmpty() && !value.equals(PLAIN)) {
                ignore("couleur et affichage (color, display)", owner + " : " + field + " " + value);
            }
        }
        if (o.has("groups")) {
            for (JsonElement parent : o.getAsJsonArray("groups")) {
                String name = known(parent.getAsString(), owner);
                if (name != null && !g.parents.contains(name)) {
                    g.parents.add(name);
                }
            }
        }
        permissions(o, owner, g.permissions);
    }

    private void user(JsonObject o) {
        Player p = new Player();
        p.name = text(o, "name");
        String owner = "joueur " + (p.name == null ? text(o, "uniqueId") : p.name);
        UUID uuid;
        try {
            uuid = UUID.fromString(text(o, "uniqueId"));
        } catch (RuntimeException invalid) {
            ignore("UUID de joueur invalide", owner);
            return;
        }
        if (o.has("groups")) {
            for (JsonElement e : o.getAsJsonArray("groups")) {
                JsonObject membership = e.getAsJsonObject();
                long expiresAt = Math.max(0, number(membership, "timeOutMillis"));
                if (expiresAt > 0 && expiresAt <= now) {
                    continue;
                }
                String name = known(text(membership, "group"), owner);
                // le groupe par défaut vaut déjà pour tous
                if (name != null && !(groups.containsKey(name) ? groups.get(name).isDefault : store.group(name).isDefault)
                        && p.groups.stream().noneMatch(m -> m.group.equals(name))) {
                    p.groups.add(new PermissionPlayer.Membership(name, expiresAt));
                }
            }
        }
        permissions(o, owner, p.permissions);
        if (!p.groups.isEmpty() || !p.permissions.isEmpty()) {
            players.put(uuid, p);
        }
    }

    private String known(String group, String owner) {
        String name = String.valueOf(group).trim().toLowerCase(Locale.ROOT);
        if (groups.containsKey(name) || store.hasGroup(name)) {
            return name;
        }
        ignore("groupe inconnu : importer d'abord permissions.json", owner + " : " + group);
        return null;
    }

    private void permissions(JsonObject holder, String owner, List<PermissionEntry> out) {
        if (holder.has("permissions")) {
            holder.getAsJsonArray("permissions").forEach(p -> permission(p.getAsJsonObject(), null, owner, out));
        }
        if (!holder.has("groupPermissions")) {
            return;
        }
        holder.getAsJsonObject("groupPermissions").entrySet().forEach(e -> {
            if (e.getValue().getAsJsonArray().isEmpty()) {
                return;
            }
            String task;
            try {
                task = PermissionStore.task(e.getKey());
            } catch (IllegalArgumentException invalid) {
                ignore("nom de groupe CloudNet qui ne peut pas être une task", owner + " : " + e.getKey());
                return;
            }
            if (task == null) {
                ignore("nom de groupe CloudNet qui ne peut pas être une task", owner + " : (vide)");
                return;
            }
            String warning = "groupe CloudNet « " + e.getKey() + " » traité comme la task du même nom";
            if (!warnings.contains(warning)) {
                warnings.add(warning);
            }
            e.getValue().getAsJsonArray().forEach(p -> permission(p.getAsJsonObject(), task, owner, out));
        });
    }

    /** {@code potency} négative : interdiction. */
    private void permission(JsonObject o, String task, String owner, List<PermissionEntry> out) {
        long expiresAt = Math.max(0, number(o, "timeOutMillis"));
        if (expiresAt > 0 && expiresAt <= now) {
            return;
        }
        boolean value = number(o, "potency") >= 0;
        try {
            PermissionStore.set(out, new PermissionEntry(PermissionStore.permission(text(o, "name")), value, task, expiresAt));
            denials |= !value;
        } catch (IllegalArgumentException invalid) {
            ignore("permission dont la forme n'est pas prise en charge", owner + " : " + text(o, "name"));
        }
    }

    private static String text(JsonObject o, String name) {
        return o.has(name) && o.get(name).isJsonPrimitive() ? o.get(name).getAsString() : null;
    }

    private static long number(JsonObject o, String name) {
        return o.has(name) && o.get(name).isJsonPrimitive() ? o.get(name).getAsLong() : 0;
    }
}
