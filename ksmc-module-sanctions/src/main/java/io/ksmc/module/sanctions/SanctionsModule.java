package io.ksmc.module.sanctions;

import com.fasterxml.jackson.databind.JsonNode;
import io.ksmc.api.module.CliCommand;
import io.ksmc.api.module.CliCommand.Argument;
import io.ksmc.api.module.DashboardPage;
import io.ksmc.api.module.KnownPlayers;
import io.ksmc.api.module.KsmcModule;
import io.ksmc.api.module.ModuleContext;
import io.ksmc.api.module.RestRoutes.Method;
import io.ksmc.api.module.RestRoutes.Request;
import io.ksmc.api.module.RestRoutes.Response;
import io.ksmc.api.module.ServiceRequest;
import io.ksmc.api.module.SignedMirror;
import io.ksmc.wire.Wire;
import io.ksmc.wire.bridge.PlayerInfo;
import io.ksmc.wire.sanctions.Durations;
import io.ksmc.wire.sanctions.Sanction;
import io.ksmc.wire.sanctions.Sanction.Type;
import io.ksmc.wire.sanctions.SanctionList;
import io.ksmc.wire.sanctions.SanctionRequest;
import io.ksmc.wire.sanctions.SanctionSettings;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** Bannissements et mutes du réseau : le module fait autorité, les bridges appliquent la copie signée des sanctions actives. */
public final class SanctionsModule implements KsmcModule {
    static final String READ = "sanctions.read";
    static final String WRITE = "sanctions.write";
    private static final int MAX_REASON = 300;
    private static final int MAX_LISTED = 1000;

    private ModuleContext ctx;
    private SanctionStore store;
    private SignedMirror mirror;
    private final KnownPlayers known = new KnownPlayers();
    private boolean requests;

    @Override
    public void onEnable(ModuleContext context) {
        ctx = context;
        mirror = new SignedMirror(ctx, SanctionList.BUCKET, () -> store.published(), () -> {
            if (!requests) {
                ctx.serviceRequests(this::fromService);
                requests = true;
            }
            known.watch(ctx);
        });
        try {
            store = new SanctionStore(ctx.dataDirectory(), System::currentTimeMillis, mirror::changed);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        onConfigChanged(ctx.config());
        routes();
        ctx.dashboardPage(new DashboardPage("Sanctions", "shield", "web/sanctions.js"));
        ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(
                Thread.ofVirtual().name("ksmc-sanctions").factory());
        ctx.registry().onDisable(timer::shutdownNow);
        timer.scheduleWithFixedDelay(store::expire, 1, 1, TimeUnit.MINUTES);
        mirror.start();
    }

    @Override
    public void onDisable() {
        mirror.stop();
    }

    /** {@code banMessage}, {@code muteMessage}, {@code mutedCommands}, {@code commands} ; une erreur garde les réglages précédents. */
    @Override
    public void onConfigChanged(JsonNode config) {
        SanctionSettings s = new SanctionSettings();
        s.banMessage = config.path("banMessage").asText(s.banMessage);
        s.muteMessage = config.path("muteMessage").asText(s.muteMessage);
        s.commands = config.path("commands").asBoolean(true);
        if (config.has("mutedCommands")) {
            if (!config.get("mutedCommands").isArray()) {
                throw new IllegalArgumentException("mutedCommands : liste attendue");
            }
            s.mutedCommands = new ArrayList<>();
            config.get("mutedCommands").forEach(c ->
                    s.mutedCommands.add(c.asText().replaceFirst("^/", "").toLowerCase(Locale.ROOT)));
        }
        store.published().put(SanctionList.SETTINGS_KEY, Wire.toJson(s));
        mirror.changed(SanctionList.SETTINGS_KEY);
    }

    // ---- Actions ---------------------------------------------------------------------------------

    private record Target(UUID uuid, String name) {
    }

    /** Joueur par UUID, ou par nom s'il a été vu sur le réseau ou déjà sanctionné. */
    private Target target(String player) {
        if (player == null || player.isBlank()) {
            throw new IllegalArgumentException("joueur manquant");
        }
        String p = player.trim();
        try {
            UUID uuid = UUID.fromString(p);
            return new Target(uuid, known.nameOf(uuid.toString()));
        } catch (IllegalArgumentException notUuid) {
            PlayerInfo seen = known.byName(p);
            UUID uuid = seen != null ? UUID.fromString(seen.uuid) : store.uuidOf(p);
            if (uuid == null) {
                throw new NoSuchElementException("joueur jamais vu sur le réseau : " + p + " (utiliser son UUID)");
            }
            return new Target(uuid, seen != null ? seen.name : p);
        }
    }

    private Sanction add(Type type, Target target, String duration, String reason, String issuer) {
        String why = reason == null ? "" : reason.trim();
        if (why.length() > MAX_REASON) {
            throw new IllegalArgumentException("motif trop long (" + MAX_REASON + " caractères au plus)");
        }
        Sanction s = store.add(type, target.uuid, target.name, Durations.parse(duration), why, issuer);
        ctx.logger().info("{} de {} ({}) par {} : {}", type, s.player, s.uuid, issuer, why);
        return s;
    }

    private Sanction revoke(Type type, Target target, String by) {
        Sanction s = store.revoke(type, target.uuid, by);
        ctx.logger().info("{} de {} ({}) levé par {}", type, s.player, s.uuid, by);
        return s;
    }

    /** Demande venue du jeu. Seuls les proxies, qui ont vérifié la permission du joueur, sont écoutés. */
    private String fromService(ServiceRequest r) {
        SanctionRequest.Reply reply = new SanctionRequest.Reply();
        try {
            if (!r.fromProxy()) {
                ctx.logger().warn("Demande de sanction refusée : {} n'est pas un proxy", r.service());
                throw new IllegalArgumentException("seul un proxy peut demander une sanction");
            }
            SanctionRequest q = Wire.fromJson(r.body(), SanctionRequest.class);
            if (q == null || q.action == null || q.type == null && q.action != SanctionRequest.Action.HISTORY) {
                throw new IllegalArgumentException("demande incomplète");
            }
            Target target = target(q.player);
            String issuer = (q.issuer == null ? "?" : q.issuer) + " (" + r.service() + ")";
            switch (q.action) {
                case ADD -> reply.sanctions.add(add(q.type, target, q.duration, q.reason, issuer));
                case REVOKE -> reply.sanctions.add(revoke(q.type, target, issuer));
                default -> reply.sanctions.addAll(store.list(target.uuid, false, 10));
            }
        } catch (RuntimeException e) {
            reply.error = e.getMessage() == null ? e.toString() : e.getMessage();
        }
        return Wire.toJson(reply);
    }

    // ---- API et CLI ------------------------------------------------------------------------------

    private interface Action {
        Object run(Request r);
    }

    private void routes() {
        route(Method.GET, "sanctions", READ, r -> {
            String player = r.queryParam("player");
            return store.list(player == null || player.isBlank() ? null : target(player).uuid,
                    Boolean.parseBoolean(r.queryParam("active")), MAX_LISTED);
        });
        for (Type type : Type.values()) {
            String path = type == Type.BAN ? "bans" : "mutes";
            route(Method.POST, path, WRITE, r -> add(type, target(r.queryParam("player")), r.queryParam("duration"),
                    r.queryParam("reason"), r.user()));
            route(Method.DELETE, path + "/{player}", WRITE, r -> revoke(type, target(r.pathParam("player")), r.user()));
        }
        Argument player = new Argument("player", "nom ou UUID", true);
        Argument duration = new Argument("duration", "30m, 12h, 7d, 2w ou perm", true);
        Argument reason = new Argument("reason", "motif, entre guillemets", false);
        command("ban", "Bannit un joueur du réseau", "POST", "bans", player, duration, reason);
        command("unban", "Lève un bannissement", "DELETE", "bans/{player}", player);
        command("mute", "Empêche un joueur d'écrire", "POST", "mutes", player, duration, reason);
        command("unmute", "Lève un mute", "DELETE", "mutes/{player}", player);
        command("list", "Historique des sanctions", "GET", "sanctions", new Argument("player", "nom ou UUID", false));
    }

    /** Erreurs de saisie en 400, objets inconnus en 404. */
    private void route(Method method, String path, String permission, Action action) {
        ctx.rest().route(method, path, permission, r -> {
            try {
                return Response.ok(action.run(r));
            } catch (IllegalArgumentException e) {
                return Response.status(400, Map.of("error", e.getMessage()));
            } catch (NoSuchElementException e) {
                return Response.status(404, Map.of("error", e.getMessage()));
            }
        });
    }

    private void command(String name, String description, String method, String path, Argument... args) {
        ctx.cliCommand(new CliCommand(name, description, List.of(args), method, path));
    }
}
