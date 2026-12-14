package io.ksmc.module.permissions;

import io.ksmc.api.module.CliCommand;
import io.ksmc.api.module.CliCommand.Argument;
import io.ksmc.api.module.DashboardPage;
import io.ksmc.api.module.KsmcModule;
import io.ksmc.api.module.ModuleContext;
import io.ksmc.api.module.RestRoutes;
import io.ksmc.api.module.RestRoutes.Method;
import io.ksmc.api.module.RestRoutes.Request;
import io.ksmc.api.module.RestRoutes.Response;
import io.ksmc.wire.Wire;
import io.ksmc.wire.bridge.BridgeSubjects;
import io.ksmc.wire.bridge.PlayerInfo;
import io.ksmc.wire.messaging.KeyValueApi;
import io.ksmc.wire.permissions.PermissionEntry;
import io.ksmc.wire.permissions.PermissionPlayer;
import io.ksmc.wire.permissions.PermissionResolver;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Permissions des joueurs. Les données vivent dans le dossier du module ; le bucket signé {@code permissions} en est une
 * copie que les bridges appliquent. Toute différence (NATS indisponible lors d'une modification, NATS recréé, entrée
 * altérée) est corrigée par la resynchronisation.
 */
public final class PermissionsModule implements KsmcModule {
    static final String READ = "permissions.read";
    static final String WRITE = "permissions.write";
    private static final int RETRY_SECONDS = 5;
    private static final int RESYNC_SECONDS = 300;
    private static final int KNOWN_PLAYERS = 50_000;

    private ModuleContext ctx;
    private PermissionStore store;
    private ScheduledExecutorService worker;
    private volatile boolean watching;
    /** Nom (minuscules) → joueur vu sur le réseau, pour désigner un joueur par son nom. */
    private final Map<String, PlayerInfo> known = Collections.synchronizedMap(new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, PlayerInfo> eldest) {
            return size() > KNOWN_PLAYERS;
        }
    });

    @Override
    public void onEnable(ModuleContext context) {
        ctx = context;
        worker = Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().name("ksmc-permissions").factory());
        ctx.registry().onDisable(worker::shutdownNow);
        try {
            store = new PermissionStore(ctx.dataDirectory(), System::currentTimeMillis, (key, json) -> later(key));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        routes(ctx.rest());
        commands();
        ctx.dashboardPage(new DashboardPage("Permissions", "key", "web/permissions.js"));
        worker.execute(this::resync);
    }

    /**
     * L'arrêt du controller passe aussi par ici : les droits ne sont retirés des serveurs que si le module est vraiment
     * désactivé ou supprimé.
     */
    @Override
    public void onDisable() {
        worker.shutdownNow();
        try {
            worker.awaitTermination(5, TimeUnit.SECONDS);
            var resource = ctx.kubernetes().resources(io.ksmc.api.model.KsmcModule.class).inNamespace(ctx.namespace())
                    .withName(ctx.descriptor().id).get();
            if (resource != null && resource.getMetadata().getDeletionTimestamp() == null && resource.getSpec().enabled) {
                return;
            }
            KeyValueApi kv = ctx.signedKv(PermissionResolver.BUCKET);
            for (String key : store.entries().keySet()) {
                kv.delete(key);
            }
            ctx.logger().info("Module désactivé : permissions retirées des serveurs (données conservées)");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            ctx.logger().warn("Permissions non retirées des serveurs : {}", e.getMessage());
        }
    }

    // ---- Diffusion -------------------------------------------------------------------------------

    private void later(String key) {
        if (!worker.isShutdown()) {
            worker.execute(() -> {
                try {
                    publish(ctx.signedKv(PermissionResolver.BUCKET), key);
                } catch (RuntimeException e) {
                    ctx.logger().warn("Permission {} enregistrée, diffusion retardée : {}", key, e.getMessage());
                    worker.schedule(() -> later(key), RETRY_SECONDS, TimeUnit.SECONDS);
                }
            });
        }
    }

    /** Écrit l'entrée si le bucket ne contient pas déjà la bonne. */
    private void publish(KeyValueApi kv, String key) {
        String expected = store.entry(key);
        KeyValueApi.Entry current = kv.get(key);
        if (Objects.equals(expected, current == null ? null : current.valueAsString())) {
            return;
        }
        if (expected == null) {
            kv.delete(key);
        } else {
            kv.put(key, expected.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
    }

    private void resync() {
        int next = RESYNC_SECONDS;
        try {
            KeyValueApi kv = ctx.signedKv(PermissionResolver.BUCKET);
            if (!watching) {
                // Entrée altérée ou périmée (aussi celles d'un module remis à zéro) : rétablie aussitôt.
                kv.watchWithCurrent(">", e -> {
                    if (!Objects.equals(store.entry(e.key), e.valueAsString())) {
                        later(e.key);
                    }
                });
                ctx.kv(BridgeSubjects.PLAYERS_BUCKET).watchWithCurrent(">", e -> seen(e.valueAsString()));
                watching = true;
            }
            for (String key : store.entries().keySet()) {
                publish(kv, key);
            }
        } catch (RuntimeException e) {
            ctx.logger().warn("Diffusion des permissions impossible pour l'instant : {}", e.getMessage());
            next = RETRY_SECONDS;
        }
        if (!worker.isShutdown()) {
            worker.schedule(this::resync, next, TimeUnit.SECONDS);
        }
    }

    private void seen(String json) {
        PlayerInfo p = json == null ? null : Wire.fromJson(json, PlayerInfo.class);
        if (p != null && p.uuid != null && p.name != null) {
            known.put(p.name.toLowerCase(Locale.ROOT), p);
        }
    }

    // ---- API -------------------------------------------------------------------------------------

    private void routes(RestRoutes rest) {
        route(rest, Method.GET, "groups", READ, r -> store.groups());
        route(rest, Method.GET, "groups/{group}", READ, r -> store.group(r.pathParam("group")));
        route(rest, Method.PUT, "groups/{group}", WRITE, r -> store.updateGroup(r.pathParam("group"), g -> {
            if (r.queryParam("priority") != null) {
                g.priority = integer(r.queryParam("priority"));
            }
            if (r.queryParam("prefix") != null) {
                g.prefix = r.queryParam("prefix");
            }
            if (r.queryParam("suffix") != null) {
                g.suffix = r.queryParam("suffix");
            }
            if (r.queryParam("default") != null) {
                g.isDefault = bool(r.queryParam("default"));
            }
        }));
        route(rest, Method.DELETE, "groups/{group}", WRITE, r -> {
            store.deleteGroup(r.pathParam("group"));
            return null;
        });
        route(rest, Method.POST, "groups/{group}/permissions", WRITE, r -> {
            PermissionEntry entry = entry(r);
            String name = store.group(r.pathParam("group")).name;
            return store.updateGroup(name, g -> PermissionStore.set(g.permissions, entry));
        });
        route(rest, Method.DELETE, "groups/{group}/permissions", WRITE, r -> {
            String name = store.group(r.pathParam("group")).name;
            return store.updateGroup(name, g -> removed(PermissionStore.unset(g.permissions, permission(r), task(r))));
        });
        route(rest, Method.POST, "groups/{group}/parents/{parent}", WRITE, r -> {
            store.addParent(r.pathParam("group"), r.pathParam("parent"));
            return store.group(r.pathParam("group"));
        });
        route(rest, Method.DELETE, "groups/{group}/parents/{parent}", WRITE, r -> {
            String name = store.group(r.pathParam("group")).name;
            return store.updateGroup(name, g -> removed(g.inherits.remove(PermissionStore.groupName(r.pathParam("parent")))));
        });

        route(rest, Method.GET, "players", READ, r -> store.players());
        route(rest, Method.GET, "players/{player}", READ, r -> {
            Target t = target(r);
            PermissionPlayer p = store.player(t.uuid);
            p.name = t.name == null ? p.name : t.name;
            return p;
        });
        route(rest, Method.DELETE, "players/{player}", WRITE, r -> {
            store.updatePlayer(target(r).uuid, null, p -> {
                p.groups.clear();
                p.permissions.clear();
            });
            return null;
        });
        route(rest, Method.POST, "players/{player}/groups/{group}", WRITE, r -> {
            Target t = target(r);
            String group = store.group(r.pathParam("group")).name;
            long expiresAt = store.expiry(r.queryParam("duration"));
            return store.updatePlayer(t.uuid, t.name, p -> {
                p.groups.removeIf(m -> m.group.equals(group));
                p.groups.add(new PermissionPlayer.Membership(group, expiresAt));
            });
        });
        route(rest, Method.DELETE, "players/{player}/groups/{group}", WRITE, r -> {
            Target t = target(r);
            String group = PermissionStore.groupName(r.pathParam("group"));
            return store.updatePlayer(t.uuid, t.name, p -> removed(p.groups.removeIf(m -> m.group.equals(group))));
        });
        route(rest, Method.POST, "players/{player}/permissions", WRITE, r -> {
            Target t = target(r);
            PermissionEntry entry = entry(r);
            return store.updatePlayer(t.uuid, t.name, p -> PermissionStore.set(p.permissions, entry));
        });
        route(rest, Method.DELETE, "players/{player}/permissions", WRITE, r -> {
            Target t = target(r);
            return store.updatePlayer(t.uuid, t.name,
                    p -> removed(PermissionStore.unset(p.permissions, permission(r), task(r))));
        });
        route(rest, Method.GET, "players/{player}/check", READ, this::check);
    }

    private interface Action {
        Object run(Request r);
    }

    /** Erreurs de saisie en 400, objets inconnus en 404 ; {@code null} : 204. */
    private static void route(RestRoutes rest, Method method, String path, String permission, Action action) {
        rest.route(method, path, permission, r -> {
            try {
                Object body = action.run(r);
                return body == null ? Response.status(204, null) : Response.ok(body);
            } catch (IllegalArgumentException e) {
                return Response.status(400, Map.of("error", e.getMessage()));
            } catch (NoSuchElementException e) {
                return Response.status(404, Map.of("error", e.getMessage()));
            }
        });
    }

    private Map<String, Object> check(Request r) {
        Target t = target(r);
        PermissionResolver resolver = new PermissionResolver(task(r), System::currentTimeMillis);
        store.entries().forEach(resolver::apply);
        PermissionResolver.Decision d = resolver.check(t.uuid.toString(), permission(r));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("permission", permission(r));
        out.put("result", d == null ? "undefined" : d.value ? "allowed" : "denied");
        out.put("matched", d == null ? null : d.matched);
        out.put("source", d == null ? "plateforme" : d.group == null ? "joueur" : "groupe " + d.group);
        return out;
    }

    private record Target(UUID uuid, String name) {
    }

    /** Joueur par UUID, ou par nom s'il a été vu sur le réseau ou est déjà enregistré. */
    private Target target(Request r) {
        String player = r.pathParam("player");
        try {
            UUID uuid = UUID.fromString(player);
            synchronized (known) {
                return new Target(uuid, known.values().stream().filter(p -> uuid.toString().equals(p.uuid))
                        .map(p -> p.name).findFirst().orElse(null));
            }
        } catch (IllegalArgumentException notUuid) {
            PlayerInfo online = known.get(player.toLowerCase(Locale.ROOT));
            UUID uuid = online != null ? UUID.fromString(online.uuid) : store.uuidOf(player);
            if (uuid == null) {
                throw new NoSuchElementException("joueur jamais vu sur le réseau : " + player + " (utiliser son UUID)");
            }
            return new Target(uuid, online == null ? null : online.name);
        }
    }

    private PermissionEntry entry(Request r) {
        String value = r.queryParam("value");
        return new PermissionEntry(permission(r), value == null || value.isBlank() || bool(value), task(r),
                store.expiry(r.queryParam("duration")));
    }

    private static String permission(Request r) {
        return PermissionStore.permission(r.queryParam("permission"));
    }

    private static String task(Request r) {
        return PermissionStore.task(r.queryParam("task"));
    }

    private static void removed(boolean done) {
        if (!done) {
            throw new NoSuchElementException("rien à retirer : entrée absente");
        }
    }

    private static int integer(String value) {
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("nombre invalide : " + value);
        }
    }

    private static boolean bool(String value) {
        return switch (value.trim().toLowerCase(Locale.ROOT)) {
            case "true" -> true;
            case "false" -> false;
            default -> throw new IllegalArgumentException("true ou false attendu : " + value);
        };
    }

    // ---- CLI -------------------------------------------------------------------------------------

    private void commands() {
        Argument group = new Argument("group", "groupe", true);
        Argument player = new Argument("player", "nom ou UUID", true);
        Argument permission = new Argument("permission", "ex. essentials.*", true);
        Argument value = new Argument("value", "true (défaut) ou false pour refuser", false);
        Argument duration = new Argument("duration", "ex. 30m, 12h, 30d ; vide : sans limite", false);
        Argument task = new Argument("task", "limite à une task", false);
        command("groups", "Liste les groupes", "GET", "groups");
        command("group", "Affiche un groupe", "GET", "groups/{group}", group);
        command("set-group", "Crée ou modifie un groupe", "PUT", "groups/{group}", group,
                new Argument("priority", "la plus haute l'emporte", false), new Argument("prefix", "préfixe", false),
                new Argument("suffix", "suffixe", false), new Argument("default", "true : groupe de tous les joueurs", false));
        command("delete-group", "Supprime un groupe", "DELETE", "groups/{group}", group);
        command("grant-group", "Accorde ou refuse une permission à un groupe", "POST", "groups/{group}/permissions",
                group, permission, value, duration, task);
        command("revoke-group", "Retire une permission d'un groupe", "DELETE", "groups/{group}/permissions",
                group, permission, task);
        command("add-parent", "Fait hériter un groupe d'un autre", "POST", "groups/{group}/parents/{parent}", group,
                new Argument("parent", "groupe hérité", true));
        command("remove-parent", "Retire un héritage", "DELETE", "groups/{group}/parents/{parent}", group,
                new Argument("parent", "groupe hérité", true));
        command("players", "Liste les joueurs enregistrés", "GET", "players");
        command("player", "Affiche un joueur", "GET", "players/{player}", player);
        command("add", "Ajoute un joueur à un groupe", "POST", "players/{player}/groups/{group}", player, group, duration);
        command("remove", "Retire un joueur d'un groupe", "DELETE", "players/{player}/groups/{group}", player, group);
        command("grant", "Accorde ou refuse une permission à un joueur", "POST", "players/{player}/permissions",
                player, permission, value, duration, task);
        command("revoke", "Retire une permission d'un joueur", "DELETE", "players/{player}/permissions",
                player, permission, task);
        command("check", "Explique la réponse pour une permission", "GET", "players/{player}/check", player, permission, task);
    }

    private void command(String name, String description, String method, String path, Argument... args) {
        ctx.cliCommand(new CliCommand(name, description, List.of(args), method, path));
    }
}
