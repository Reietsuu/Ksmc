package io.ksmc.bridge;

import io.ksmc.messaging.nats.Origin;
import io.ksmc.wire.Wire;
import io.ksmc.wire.bridge.BridgeSubjects;
import io.ksmc.wire.sanctions.Durations;
import io.ksmc.wire.sanctions.Report;
import io.ksmc.wire.sanctions.Sanction;
import io.ksmc.wire.sanctions.SanctionList;
import io.ksmc.wire.sanctions.SanctionRequest;
import io.ksmc.wire.sanctions.SanctionSettings;
import java.nio.charset.Charset;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Sanctions et signalements vus par ce service : copie locale du bucket {@code sanctions}, valable même cloud injoignable. Sans le
 * module, personne n'est sanctionné et les commandes restent désactivées.
 */
public final class NetworkSanctions {
    public static final List<String> COMMANDS = Collections.unmodifiableList(
            Arrays.asList("ban", "unban", "mute", "unmute", "warn", "unwarn", "sanctions", "report", "reports"));
    /** Reçoit les signalements en jeu. */
    static final String NOTIFY_PERMISSION = "ksmc.reports.notify";
    /** Au-delà, une entrée reçue au démarrage n'est plus une nouveauté à annoncer. */
    private static final long NEWS_MS = 30_000;
    private static final Charset UTF8 = Charset.forName("UTF-8");

    private final KsmcBridge bridge;
    private final SanctionList list = new SanctionList();
    final SignedEntries entries;

    NetworkSanctions(KsmcBridge bridge, BridgeEnv env) {
        this.bridge = bridge;
        this.entries = new SignedEntries(SanctionList.BUCKET, env.signingKey, new SignedEntries.Sink() {
            public void apply(String key, String json) {
                list.apply(key, json);
            }
        });
    }

    /** Message de refus si ce joueur est banni, sinon {@code null}. */
    public String banMessage(String uuid) {
        return message(Sanction.Type.BAN, uuid);
    }

    /** Message à afficher si ce joueur ne peut pas écrire, sinon {@code null}. */
    public String muteMessage(String uuid) {
        return message(Sanction.Type.MUTE, uuid);
    }

    /** Comme {@link #muteMessage}, seulement si {@code line} est une commande de message ({@code /msg Bob salut}). */
    public String mutedCommand(String uuid, String line) {
        return list.mutedCommand(line) ? muteMessage(uuid) : null;
    }

    private String message(Sanction.Type type, String uuid) {
        long now = System.currentTimeMillis();
        Sanction s = list.active(type, uuid, now);
        return s == null ? null : list.message(s, now);
    }

    /** Nouvel avertissement de ce joueur à lui montrer, sinon {@code null}. */
    String newWarning(String uuid) {
        long now = System.currentTimeMillis();
        Sanction s = list.active(Sanction.Type.WARN, uuid, now);
        return s == null || now - s.createdAt > NEWS_MS ? null : list.message(s, now);
    }

    /** Nouveau signalement à montrer à l'équipe, sinon {@code null}. @param key clé du bucket */
    String newReport(String key) {
        Report r = list.report(key);
        SanctionSettings s = list.settings();
        return r == null || s == null || System.currentTimeMillis() - r.createdAt > NEWS_MS ? null
                : s.reportMessage.replace("{player}", r.player).replace("{reason}", plain(r.reason))
                        .replace("{server}", r.server == null ? "?" : r.server).replace("{id}", r.id);
    }

    /** Texte libre d'un joueur : sans codes de couleur. */
    private static String plain(String text) {
        return text.replace("&", "").replace("§", "");
    }

    /** Vrai si les proxies doivent proposer {@link #COMMANDS}. */
    public boolean commandsEnabled() {
        SanctionSettings s = list.settings();
        return s != null && s.commands;
    }

    /** Exécute une commande (bloquant, quelques secondes au plus) ; lignes à afficher, codes {@code &}. */
    public List<String> execute(Router.Permissions perms, String issuer, String name, String[] args) {
        return execute(perms, null, issuer, name, args);
    }

    /** @param uuid auteur, ou {@code null} pour la console */
    List<String> execute(Router.Permissions perms, String uuid, String issuer, String name, String[] args) {
        if (!commandsEnabled()) {
            return line("&cSanctions désactivées (module sanctions).");
        }
        if ("report".equals(name)) {
            return report(uuid, issuer, args);
        }
        if (!perms.has(NetworkCommands.PERMISSION_PREFIX + name)) {
            return line("&cTu n'as pas la permission.");
        }
        if ("reports".equals(name)) {
            return reports(uuid, issuer, args);
        }
        boolean warn = "warn".equals(name);
        boolean add = "ban".equals(name) || "mute".equals(name) || warn;
        if (args.length < 1) {
            return line("&cUsage : /" + name + " <joueur>" + (warn ? " <motif>" : add ? " [durée] [motif]" : ""));
        }
        SanctionRequest q = new SanctionRequest();
        q.player = args[0];
        q.issuer = issuer;
        q.issuerUuid = uuid;
        q.type = name.endsWith("ban") ? Sanction.Type.BAN : name.endsWith("warn") ? Sanction.Type.WARN : Sanction.Type.MUTE;
        q.action = add ? SanctionRequest.Action.ADD
                : "sanctions".equals(name) ? SanctionRequest.Action.HISTORY : SanctionRequest.Action.REVOKE;
        if (add) {
            int from = 1;
            if (!warn && args.length > 1 && (Durations.isDuration(args[1]) || "perm".equalsIgnoreCase(args[1]))) {
                q.duration = args[1];
                from = 2;
            }
            q.reason = join(args, from);
        }
        return send(q);
    }

    private static String join(String[] args, int from) {
        StringBuilder b = new StringBuilder();
        for (int i = from; i < args.length; i++) {
            b.append(i == from ? "" : " ").append(args[i]);
        }
        return b.toString();
    }

    private List<String> report(String uuid, String issuer, String[] args) {
        if (uuid == null) {
            return line("&cCommande réservée aux joueurs.");
        }
        if (args.length < 2) {
            return line("&cUsage : /report <joueur> <motif>");
        }
        SanctionRequest q = new SanctionRequest();
        q.action = SanctionRequest.Action.REPORT;
        q.player = args[0];
        q.reason = join(args, 1);
        q.issuer = issuer;
        q.issuerUuid = uuid;
        q.server = bridge.serverOf(uuid);
        return send(q);
    }

    private List<String> reports(String uuid, String issuer, String[] args) {
        if (args.length == 2 && "close".equalsIgnoreCase(args[0])) {
            SanctionRequest q = new SanctionRequest();
            q.action = SanctionRequest.Action.CLOSE_REPORT;
            q.report = args[1];
            q.issuer = issuer;
            q.issuerUuid = uuid;
            return send(q);
        }
        List<Report> open = list.reports();
        if (open.isEmpty()) {
            return line("&aAucun signalement à traiter.");
        }
        List<String> out = new ArrayList<String>();
        out.add("&eSignalements à traiter : " + open.size() + " &7- /reports close <id>");
        for (Report r : open.subList(0, Math.min(10, open.size()))) {
            out.add("&8" + r.id + " &f" + r.player + " &7sur " + (r.server == null ? "?" : r.server) + " : &f" + plain(r.reason));
        }
        return out;
    }

    private List<String> send(SanctionRequest q) {
        try {
            SanctionRequest.Reply reply = request(q);
            return reply.error != null ? line("&c" + reply.error) : describe(q, reply.sanctions);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return line("&cInterrompu.");
        } catch (RuntimeException e) {
            return line("&cÉchec : " + e.getMessage());
        }
    }

    private SanctionRequest.Reply request(SanctionRequest q) throws InterruptedException {
        String subject = BridgeSubjects.moduleRequest(bridge.env().namespace, SanctionList.MODULE, bridge.env().service);
        io.nats.client.Message m = bridge.connected().connection().request(Origin.request(subject, Wire.toJson(q)),
                Duration.ofSeconds(5));
        SanctionRequest.Reply reply = m == null || m.isStatusMessage() ? null
                : Wire.fromJson(new String(m.getData(), UTF8), SanctionRequest.Reply.class);
        if (reply == null) {
            throw new IllegalStateException("le module sanctions ne répond pas, rien n'est confirmé");
        }
        return reply;
    }

    private static List<String> describe(SanctionRequest q, List<Sanction> sanctions) {
        long now = System.currentTimeMillis();
        if (q.action == SanctionRequest.Action.REPORT) {
            return line("&aMerci, ton signalement a été transmis à l'équipe.");
        }
        if (q.action == SanctionRequest.Action.CLOSE_REPORT) {
            return line("&aSignalement " + q.report + " traité.");
        }
        if (q.action == SanctionRequest.Action.HISTORY) {
            List<String> out = new ArrayList<String>();
            out.add(sanctions.isEmpty() ? "&eAucune sanction pour " + q.player + "." : "&eSanctions de " + q.player + " :");
            for (Sanction s : sanctions) {
                String state = s.revokedAt != 0 ? "&7levée par " + s.revokedBy
                        : s.activeAt(now) ? "&cfin : " + Durations.end(s.expiresAt, now) : "&7terminée";
                out.add("&8" + s.id + " &f" + (s.type == null ? "?" : s.type.name().toLowerCase(java.util.Locale.ROOT)) + " &7par " + s.issuer + " : &f"
                        + (s.reason == null || s.reason.isEmpty() ? "sans motif" : s.reason) + " " + state);
            }
            return out;
        }
        List<String> out = new ArrayList<String>();
        for (Sanction s : sanctions) {
            out.add(describe(q.action == SanctionRequest.Action.ADD, s, now));
        }
        return out;
    }

    private static String describe(boolean added, Sanction s, long now) {
        String player = s.player == null ? s.uuid : s.player;
        if (s.type == Sanction.Type.WARN) {
            return added ? "&a" + player + " a reçu un avertissement." : "&aDernier avertissement de " + player + " retiré.";
        }
        String what = s.type == Sanction.Type.BAN ? "banni" : "mute";
        return added
                ? "&a" + player + " est " + what + ", fin : " + Durations.end(s.expiresAt, now) + "."
                : "&a" + player + " n'est plus " + what + ".";
    }

    private static List<String> line(String text) {
        return Collections.singletonList(text);
    }
}
