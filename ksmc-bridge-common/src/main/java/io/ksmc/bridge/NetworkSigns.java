package io.ksmc.bridge;

import io.ksmc.messaging.nats.NatsMessaging;
import io.ksmc.wire.Wire;
import io.ksmc.wire.bridge.BridgeSubjects;
import io.ksmc.wire.bridge.PlayerAction;
import io.ksmc.wire.bridge.PlayerInfo;
import io.ksmc.wire.messaging.ChannelMessage;
import io.ksmc.wire.messaging.KeyValueApi;
import io.ksmc.wire.messaging.Target;
import io.ksmc.wire.signs.NpcInfo;
import io.ksmc.wire.signs.SignBoard;
import io.ksmc.wire.signs.SignInfo;
import io.ksmc.wire.signs.SignSettings;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Panneaux de connexion de ce serveur, indépendamment de la plateforme qui les dessine. */
public final class NetworkSigns {
    private final KsmcBridge bridge;
    private final String task;
    private final SignBoard board;
    final SignedEntries entries;

    NetworkSigns(KsmcBridge bridge, BridgeEnv env) {
        this.bridge = bridge;
        this.task = env.task;
        this.board = new SignBoard(env.task, env.service);
        this.entries = new SignedEntries(SignBoard.BUCKET, env.signingKey, new SignedEntries.Sink() {
            public void apply(String key, String json) {
                board.apply(key, json);
            }
        });
    }

    /** Panneaux à dessiner, avec leur service et leur texte du moment. */
    public List<SignBoard.View> update() {
        return board.update(bridge.registry().all());
    }

    /** PNJ à montrer, avec leur texte et leur destination du moment. */
    public List<SignBoard.NpcView> npcs() {
        return board.npcs(bridge.registry().all());
    }

    /** Comme {@link #refusal}, mais un service plein est accepté si le réseau a une file d'attente : le proxy y mettra le joueur. */
    public String clickRefusal(SignBoard.View view, Router.Permissions perms) {
        return SignSettings.FULL.equals(view.situation) && bridge.queue().enabled() ? null : refusal(view, perms);
    }

    /** Raison de refuser ce clic, ou {@code null} : le joueur peut être envoyé. */
    public static String refusal(SignBoard.View view, Router.Permissions perms) {
        if (view.service == null) {
            return "Aucun serveur disponible pour l'instant.";
        }
        if (SignSettings.FULL.equals(view.situation)) {
            return view.service.name + " est complet.";
        }
        if (SignSettings.STARTING.equals(view.situation)) {
            return view.service.name + " démarre, réessaie dans un instant.";
        }
        if (SignSettings.MAINTENANCE.equals(view.situation)
                && (!view.service.isRunning() || !perms.has("ksmc.maintenance.bypass"))) {
            return view.service.name + " est en maintenance.";
        }
        return null;
    }

    /** Fait envoyer le joueur par son proxy (bloquant) ; message d'erreur, ou {@code null} si c'est fait. */
    public String connect(String uuid, String service) {
        try {
            KeyValueApi.Entry e = messaging().keyValue(BridgeSubjects.PLAYERS_BUCKET).get(uuid);
            PlayerInfo player = e == null ? null : Wire.fromJson(e.valueAsString(), PlayerInfo.class);
            if (player == null || player.proxy == null) {
                return "Connexion impossible : tu n'es pas passé par un proxy du réseau.";
            }
            PlayerAction send = PlayerAction.of(PlayerAction.Type.SEND, uuid);
            send.targetService = service;
            String result = bridge.act(player.proxy, send);
            return "ok".equals(result) ? null : "Connexion impossible : " + result;
        } catch (RuntimeException e) {
            return "Connexion impossible : " + e.getMessage();
        }
    }

    /** Crée ou redirige un panneau (bloquant) ; message d'erreur, ou {@code null} si c'est fait. */
    public String create(String world, int x, int y, int z, String target) {
        return request("create", new SignInfo(task, world, x, y, z, target));
    }

    public String remove(String world, int x, int y, int z) {
        return request("remove", new SignInfo(task, world, x, y, z, null));
    }

    /** Crée un PNJ sur les serveurs de cette task (bloquant) ; message d'erreur, ou {@code null} si c'est fait. */
    public String createNpc(NpcInfo npc) {
        npc.task = task;
        return request("createNpc", npc);
    }

    public String removeNpc(NpcInfo npc) {
        return request("removeNpc", npc);
    }

    private String request(String action, Object sign) {
        try {
            ChannelMessage reply = messaging().channels().request(ChannelMessage.of(SignBoard.CHANNEL, action)
                    .target(Target.controller()).data(sign), 5000).get(6, TimeUnit.SECONDS);
            return "ok".equals(reply.message) ? null : reply.message;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "interrompu";
        } catch (Exception e) {
            return "le module signs ne répond pas (est-il activé ?)";
        }
    }

    private NatsMessaging messaging() {
        NatsMessaging m = bridge.messaging();
        if (m == null) {
            throw new IllegalStateException("cloud injoignable");
        }
        return m;
    }
}
