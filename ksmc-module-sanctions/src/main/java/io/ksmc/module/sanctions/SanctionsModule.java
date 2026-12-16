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
import io.ksmc.wire.permissions.PermissionResolver;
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

/** Bannissements, mutes, avertissements et signalements du réseau : le module fait autorité, les bridges appliquent la copie signée des sanctions actives. */
public final class SanctionsModule implements KsmcModule {
    static final String READ = "sanctions.read";
    static final String WRITE = "sanctions.write";
    private static final int MAX_REASON = 300;
    private static final int MAX_LISTED = 1000;

    private ModuleContext ctx;
    /** Sanction posée d'elle-même au énième avertissement en cours. */
    private record Step(int warnings, Type type, String duration) {
    }

    private SanctionStore store;
    private ReportStore reports;
    /** Copie des groupes du module {@code permissions}, pour la hiérarchie ; vide sans lui. */
    private final PermissionResolver ranks = new PermissionResolver(null, System::currentTimeMillis);
    private volatile boolean hierarchy = true;
    private volatile String warnDuration = "30d";
    private volatile List<Step> steps = List.of();
    private SignedMirror mirror;
    private final KnownPlayers known = new KnownPlayers();
    private boolean requests;

    @Override
    public void onEnable(ModuleContext context) {
        ctx = context;
        mirror = new SignedMirror(ctx, SanctionList.BUCKET, () -> store.published(), () -> {
            known.watch(ctx);
            ctx.signedKv(PermissionResolver.BUCKET).watchWithCurrent(">", e -> ranks.apply(e.key, e.valueAsString()));
            if (!requests) { // après les rangs : ils décident qui peut sanctionner qui
                ctx.serviceRequests(this::fromService);
                requests = true;
            }
        });
        try {
            store = new SanctionStore(ctx.dataDirectory(), System::currentTimeMillis, mirror::changed);
            reports = new ReportStore(ctx.dataDirectory(), System::currentTimeMillis, store.published(), mirror::changed);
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

    /**
     * {@code banMessage}, {@code muteMessage}, {@code mutedCommands}, {@code commands}, {@code hierarchy},
     * {@code warnDuration}, {@code warnSteps}... ; une erreur garde les réglages précédents.
     */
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
        s.warnMessage = config.path("warnMessage").asText(s.warnMessage);
        s.reportMessage = config.path("reportMessage").asText(s.reportMessage);
        String duration = config.path("warnDuration").asText("30d");
        Durations.parse(duration);
        List<Step> escalation = steps(config.path("warnSteps"));
        warnDuration = duration;
        steps = escalation;
        hierarchy = config.path("hierarchy").asBoolean(true);
        store.published().put(SanctionList.SETTINGS_KEY, Wire.toJson(s));
        mirror.changed(SanctionList.SETTINGS_KEY);
    }

    private static List<Step> steps(JsonNode config) {
        List<Step> out = new ArrayList<>();
        for (JsonNode n : config) {
            String action = n.path("action").asText("");
            int warnings = n.path("warnings").asInt(0);
            if (warnings < 1 || !action.equals("ban") && !action.equals("mute")) {
                throw new IllegalArgumentException("warnSteps : {warnings: 3, action: mute ou ban, duration: 1h} attendu");
            }
            String duration = n.path("duration").asText("perm");
            Durations.parse(duration);
            out.add(new Step(warnings, action.equals("ban") ? Type.BAN : Type.MUTE, duration));
        }
        return out;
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

    /** Avertissement, suivi de la sanction prévue à ce nombre d'avertissements s'il y en a une. */
    private List<Sanction> warn(Target target, String reason, String issuer) {
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("motif obligatoire pour un avertissement");
        }
        List<Sanction> out = new ArrayList<>();
        out.add(add(Type.WARN, target, warnDuration, reason, issuer));
        int count = store.warnings(target.uuid).size();
        for (Step step : steps) {
            if (step.warnings == count) {
                String why = count + " avertissements, dernier motif : " + reason.trim();
                out.add(add(step.type, target, step.duration, why.substring(0, Math.min(why.length(), MAX_REASON)), "automatique"));
            }
        }
        return out;
    }

    private int rank(String uuid) {
        var groups = ranks.groupsOf(uuid);
        return groups.isEmpty() ? Integer.MIN_VALUE : groups.get(0).priority;
    }

    /** Un joueur ne sanctionne pas un membre de l'équipe de rang égal ou supérieur. La console, l'API et la CLI ne sont pas limitées. */
    private void checkRank(String issuerUuid, Target target) {
        int wanted = rank(target.uuid.toString());
        if (hierarchy && issuerUuid != null && wanted > rank("") && rank(issuerUuid) <= wanted) {
            throw new IllegalArgumentException("tu ne peux pas sanctionner un joueur de rang égal ou supérieur au tien");
        }
    }

    private void report(SanctionRequest q) {
        if (q.issuerUuid == null || q.issuer == null) {
            throw new IllegalArgumentException("commande réservée aux joueurs");
        }
        if (q.reason == null || q.reason.isBlank() || q.reason.length() > MAX_REASON) {
            throw new IllegalArgumentException("motif obligatoire, " + MAX_REASON + " caractères au plus");
        }
        Target target = target(q.player);
        if (target.uuid.toString().equals(q.issuerUuid)) {
            throw new IllegalArgumentException("tu ne peux pas te signaler toi-même");
        }
        reports.add(target.uuid.toString(), target.name == null ? q.player : target.name, q.issuerUuid, q.issuer, q.server,
                q.reason.trim());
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
            if (q == null || q.action == null || q.type == null && (q.action == SanctionRequest.Action.ADD || q.action == SanctionRequest.Action.REVOKE)) {
                throw new IllegalArgumentException("demande incomplète");
            }
            String issuer = (q.issuer == null ? "?" : q.issuer) + " (" + r.service() + ")";
            switch (q.action) {
                case ADD -> {
                    Target target = target(q.player);
                    checkRank(q.issuerUuid, target);
                    if (q.type == Type.WARN) {
                        reply.sanctions.addAll(warn(target, q.reason, issuer));
                    } else {
                        reply.sanctions.add(add(q.type, target, q.duration, q.reason, issuer));
                    }
                }
                case REVOKE -> {
                    Target target = target(q.player);
                    checkRank(q.issuerUuid, target);
                    reply.sanctions.add(revoke(q.type, target, issuer));
                }
                case REPORT -> report(q);
                case CLOSE_REPORT -> reports.close(q.report == null ? "" : q.report, issuer);
                default -> reply.sanctions.addAll(store.list(target(q.player).uuid, false, 10));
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
        route(Method.POST, "warnings", WRITE, r -> warn(target(r.queryParam("player")), r.queryParam("reason"), r.user()));
        route(Method.DELETE, "warnings/{player}", WRITE, r -> revoke(Type.WARN, target(r.pathParam("player")), r.user()));
        route(Method.GET, "reports", READ, r -> reports.list(!"false".equals(r.queryParam("open"))));
        route(Method.DELETE, "reports/{id}", WRITE, r -> reports.close(r.pathParam("id"), r.user()));
        for (Type type : List.of(Type.BAN, Type.MUTE)) {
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
        command("warn", "Avertit un joueur", "POST", "warnings", player, new Argument("reason", "motif, entre guillemets", true));
        command("unwarn", "Retire le dernier avertissement", "DELETE", "warnings/{player}", player);
        command("reports", "Signalements à traiter", "GET", "reports");
        command("close", "Marque un signalement comme traité", "DELETE", "reports/{id}", new Argument("id", "identifiant", true));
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
