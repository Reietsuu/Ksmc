package io.ksmc.bridge;

import io.ksmc.messaging.nats.Origin;
import io.ksmc.wire.Wire;
import io.ksmc.wire.bridge.BridgeSubjects;
import io.ksmc.wire.bridge.PlayerAction;
import io.ksmc.wire.bridge.PlayerInfo;
import io.ksmc.wire.bridge.ServiceInfo;
import io.ksmc.wire.messaging.KeyValueApi;
import io.ksmc.wire.party.Party;
import io.ksmc.wire.party.PartyRequest;
import java.nio.charset.Charset;
import java.time.Duration;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;

/** Groupes d'amis, côté proxy : commande {@code /party} et envoi des membres là où va leur chef. Sans le module, ne fait rien. */
public final class NetworkParty {
    public static final List<String> COMMANDS = Collections.singletonList("party");
    private static final List<String> USAGE = Arrays.asList("&e/party invite <joueur>&7 : inviter", "&e/party accept [joueur]&7 : accepter",
            "&e/party leave&7 : quitter", "&e/party kick <joueur>&7 : retirer", "&e/party list&7 : voir le groupe");
    private static final Charset UTF8 = Charset.forName("UTF-8");

    private final KsmcBridge bridge;
    private final Platform platform;
    private final Executor worker;
    private final Map<String, Party> parties = new ConcurrentHashMap<String, Party>();
    private volatile Party.Settings settings;
    final SignedEntries entries;

    NetworkParty(KsmcBridge bridge, BridgeEnv env, Platform platform, Executor worker) {
        this.bridge = bridge;
        this.platform = platform;
        this.worker = worker;
        this.entries = new SignedEntries(Party.BUCKET, env.signingKey, new SignedEntries.Sink() {
            public void apply(String key, String json) {
                if (Party.SETTINGS_KEY.equals(key)) {
                    settings = json == null ? null : Wire.fromJson(json, Party.Settings.class);
                } else if (key.startsWith(Party.PARTY_KEY)) {
                    Party p = json == null ? null : Wire.fromJson(json, Party.class);
                    if (p == null) {
                        parties.remove(key.substring(Party.PARTY_KEY.length()));
                    } else {
                        parties.put(key.substring(Party.PARTY_KEY.length()), p);
                    }
                }
            }
        });
    }

    boolean enabled() {
        return settings != null;
    }

    /** Places à trouver pour ce joueur : celles de son groupe s'il en est le chef, sinon la sienne. */
    int size(String uuid) {
        Party p = settings == null ? null : parties.get(uuid);
        return p == null ? 1 : p.members.size();
    }

    private Party of(String uuid) {
        for (Party p : parties.values()) {
            if (p.members.containsKey(uuid)) {
                return p;
            }
        }
        return null;
    }

    /** Le joueur est arrivé sur {@code server} : s'il est chef, son groupe le suit. */
    void switched(final String uuid, final String server) {
        final Party p = settings == null ? null : parties.get(uuid);
        ServiceInfo info = p == null ? null : bridge.registry().get(server);
        if (info == null || info.fallback && !settings.followToLobby || bridge.queue().isWaitingRoom(info)) {
            return;
        }
        worker.execute(new Runnable() {
            public void run() {
                for (String member : p.members.keySet()) {
                    if (!member.equals(uuid)) {
                        follow(member, server);
                    }
                }
            }
        });
    }

    private void follow(String member, String server) {
        try {
            PlayerInfo player = player(member);
            if (player == null || player.proxy == null || server.equals(player.server)) {
                return;
            }
            PlayerAction send = PlayerAction.of(PlayerAction.Type.SEND, member);
            send.targetService = server;
            send.reserved = true;
            String result = bridge.act(player.proxy, send);
            if (!"ok".equals(result)) {
                bridge.log("[ksmc] " + player.name + " n'a pas suivi son groupe sur " + server + " : " + result);
            }
        } catch (RuntimeException e) {
            bridge.log("[ksmc] groupe : " + e.getMessage());
        }
    }

    private PlayerInfo player(String uuid) {
        KeyValueApi.Entry e = bridge.connected().keyValue(BridgeSubjects.PLAYERS_BUCKET).get(uuid);
        return e == null ? null : Wire.fromJson(e.valueAsString(), PlayerInfo.class);
    }

    /** Exécute {@code /party} (bloquant, quelques secondes au plus). @param uuid {@code null} pour la console */
    List<String> execute(String uuid, String name, String[] args) {
        if (settings == null) {
            return Collections.singletonList("&cGroupes désactivés (module party).");
        }
        if (uuid == null) {
            return Collections.singletonList("&cCommande réservée aux joueurs.");
        }
        String action = args.length == 0 ? "help" : args[0].toLowerCase(Locale.ROOT);
        PartyRequest q = new PartyRequest();
        q.uuid = uuid;
        q.name = name;
        q.target = args.length > 1 ? args[1] : null;
        if ("list".equals(action)) {
            return Collections.singletonList(list(of(uuid)));
        } else if ("invite".equals(action)) {
            q.action = PartyRequest.Action.INVITE;
        } else if ("accept".equals(action)) {
            q.action = PartyRequest.Action.ACCEPT;
        } else if ("leave".equals(action)) {
            q.action = PartyRequest.Action.LEAVE;
        } else if ("kick".equals(action)) {
            q.action = PartyRequest.Action.KICK;
        } else {
            return USAGE;
        }
        try {
            final PartyRequest.Reply reply = request(q);
            if (reply.error != null) {
                return Collections.singletonList("&c" + reply.error);
            }
            worker.execute(new Runnable() {
                public void run() {
                    for (Map.Entry<String, String> e : reply.notify.entrySet()) {
                        tell(e.getKey(), e.getValue());
                    }
                }
            });
            return reply.lines;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Collections.singletonList("&cInterrompu.");
        } catch (RuntimeException e) {
            return Collections.singletonList("&cÉchec : " + e.getMessage());
        }
    }

    private static String list(Party p) {
        if (p == null) {
            return "&eTu n'es dans aucun groupe. &7/party invite <joueur>";
        }
        StringBuilder b = new StringBuilder("&eGroupe (" + p.members.size() + ") : &6" + p.members.get(p.leader) + " &7(chef)");
        for (Map.Entry<String, String> m : p.members.entrySet()) {
            if (!m.getKey().equals(p.leader)) {
                b.append("&7, &f").append(m.getValue());
            }
        }
        return b.toString();
    }

    private void tell(String uuid, String message) {
        try {
            PlayerInfo player = player(uuid);
            if (player != null && player.proxy != null) {
                PlayerAction a = PlayerAction.of(PlayerAction.Type.MESSAGE, uuid);
                a.text = message;
                bridge.act(player.proxy, a);
            }
        } catch (RuntimeException e) {
            bridge.log("[ksmc] message de groupe non remis : " + e.getMessage());
        }
    }

    private PartyRequest.Reply request(PartyRequest q) throws InterruptedException {
        String subject = BridgeSubjects.moduleRequest(bridge.env().namespace, Party.MODULE, bridge.env().service);
        io.nats.client.Message m = bridge.connected().connection().request(Origin.request(subject, Wire.toJson(q)), Duration.ofSeconds(5));
        PartyRequest.Reply reply = m == null || m.isStatusMessage() ? null
                : Wire.fromJson(new String(m.getData(), UTF8), PartyRequest.Reply.class);
        if (reply == null) {
            throw new IllegalStateException("le module party ne répond pas");
        }
        return reply;
    }
}
