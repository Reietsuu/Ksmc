package io.ksmc.bridge;

import io.ksmc.messaging.nats.Origin;
import io.ksmc.wire.Wire;
import io.ksmc.wire.bridge.BridgeSubjects;
import io.ksmc.wire.sanctions.Durations;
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
 * Bannissements et mutes vus par ce service : copie locale du bucket {@code sanctions}, valable même cloud injoignable. Sans le
 * module, personne n'est sanctionné et les commandes restent désactivées.
 */
public final class NetworkSanctions {
    public static final List<String> COMMANDS = Collections.unmodifiableList(
            Arrays.asList("ban", "unban", "mute", "unmute", "sanctions"));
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

    /** Vrai si les proxies doivent proposer {@link #COMMANDS}. */
    public boolean commandsEnabled() {
        SanctionSettings s = list.settings();
        return s != null && s.commands;
    }

    /** Exécute une commande (bloquant, quelques secondes au plus) ; lignes à afficher, codes {@code &}. */
    public List<String> execute(Router.Permissions perms, String issuer, String name, String[] args) {
        if (!commandsEnabled()) {
            return line("&cSanctions désactivées (module sanctions).");
        }
        if (!perms.has(NetworkCommands.PERMISSION_PREFIX + name)) {
            return line("&cTu n'as pas la permission.");
        }
        boolean add = "ban".equals(name) || "mute".equals(name);
        if (args.length < 1) {
            return line("&cUsage : /" + name + " <joueur>" + (add ? " [durée] [motif]" : ""));
        }
        SanctionRequest q = new SanctionRequest();
        q.player = args[0];
        q.issuer = issuer;
        q.type = name.endsWith("ban") ? Sanction.Type.BAN : Sanction.Type.MUTE;
        q.action = add ? SanctionRequest.Action.ADD
                : "sanctions".equals(name) ? SanctionRequest.Action.HISTORY : SanctionRequest.Action.REVOKE;
        if (add) {
            int from = 1;
            if (args.length > 1 && (Durations.isDuration(args[1]) || "perm".equalsIgnoreCase(args[1]))) {
                q.duration = args[1];
                from = 2;
            }
            StringBuilder reason = new StringBuilder();
            for (int i = from; i < args.length; i++) {
                reason.append(i == from ? "" : " ").append(args[i]);
            }
            q.reason = reason.toString();
        }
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
        if (q.action == SanctionRequest.Action.HISTORY) {
            List<String> out = new ArrayList<String>();
            out.add(sanctions.isEmpty() ? "&eAucune sanction pour " + q.player + "." : "&eSanctions de " + q.player + " :");
            for (Sanction s : sanctions) {
                String state = s.revokedAt != 0 ? "&7levée par " + s.revokedBy
                        : s.activeAt(now) ? "&cfin : " + Durations.end(s.expiresAt, now) : "&7terminée";
                out.add("&8" + s.id + " &f" + (s.type == Sanction.Type.BAN ? "ban" : "mute") + " &7par " + s.issuer + " : &f"
                        + (s.reason == null || s.reason.isEmpty() ? "sans motif" : s.reason) + " " + state);
            }
            return out;
        }
        Sanction s = sanctions.get(0);
        String player = s.player == null ? s.uuid : s.player;
        String what = s.type == Sanction.Type.BAN ? "banni" : "mute";
        return line(q.action == SanctionRequest.Action.ADD
                ? "&a" + player + " est " + what + ", fin : " + Durations.end(s.expiresAt, now) + "."
                : "&a" + player + " n'est plus " + what + ".");
    }

    private static List<String> line(String text) {
        return Collections.singletonList(text);
    }
}
