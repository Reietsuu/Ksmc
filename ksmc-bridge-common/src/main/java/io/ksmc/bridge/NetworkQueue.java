package io.ksmc.bridge;

import io.ksmc.messaging.nats.NatsMessaging;
import io.ksmc.messaging.nats.Origin;
import io.ksmc.wire.Wire;
import io.ksmc.wire.bridge.BridgeSubjects;
import io.ksmc.wire.bridge.ServiceInfo;
import io.ksmc.wire.queue.QueueReply;
import io.ksmc.wire.queue.QueueRequest;
import io.ksmc.wire.queue.QueueSettings;
import java.nio.charset.Charset;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * File d'attente des services pleins, côté proxy : retient les joueurs qui visent un service plein, annonce leur attente au module et les
 * envoie quand il accorde une place. Sans le module, ne retient personne.
 */
public final class NetworkQueue {
    public static final List<String> COMMANDS = Collections.singletonList("queue");
    static final long POLL_SECONDS = 2;
    /** Sans réponse du module pendant ce temps, le proxy décide seul. */
    static final long SILENCE_MS = 10_000;
    /** Durée pendant laquelle un envoi décidé ici passe sans être retenu. */
    private static final long SEND_MS = 10_000;
    private static final long NOTICE_MS = 10_000;
    private static final int MAX_ATTEMPTS = 3;
    private static final Charset UTF8 = Charset.forName("UTF-8");

    private static final class Wait {
        final QueueRequest.Waiting info = new QueueRequest.Waiting();
        volatile String service;
        volatile long sentAt;
        volatile int attempts;
        volatile int position;
        volatile int size;
        volatile int notifiedPosition;
        volatile long notifiedAt;
        /** Arrivé pendant que les lobbies étaient pleins : patiente dans la salle d'attente. */
        boolean entrance;
    }

    private final KsmcBridge bridge;
    private final Platform platform;
    private final Map<String, Wait> waiting = new ConcurrentHashMap<String, Wait>();
    /** Tasks qui ont une file, sur n'importe quel proxy. */
    private final Set<String> queuedTasks = Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());
    /** « uuid service » → date : passages sans file accordés aux membres d'un groupe. */
    private final Map<String, Long> passes = new ConcurrentHashMap<String, Long>();
    private volatile QueueSettings settings;
    private volatile long lastReply;
    private boolean announced;
    final SignedEntries entries;

    NetworkQueue(KsmcBridge bridge, BridgeEnv env, Platform platform) {
        this.bridge = bridge;
        this.platform = platform;
        this.entries = new SignedEntries(QueueSettings.BUCKET, env.signingKey, new SignedEntries.Sink() {
            public void apply(String key, String json) {
                NetworkQueue.this.apply(key, json);
            }
        });
    }

    private void apply(String key, String json) {
        if (QueueSettings.SETTINGS_KEY.equals(key)) {
            settings = json == null ? null : Wire.fromJson(json, QueueSettings.class);
            if (settings == null) {
                release();
            }
        } else if (key.startsWith(QueueSettings.WAITING_KEY)) {
            String task = key.substring(QueueSettings.WAITING_KEY.length());
            if (json == null) {
                queuedTasks.remove(task);
            } else {
                queuedTasks.add(task);
            }
        }
    }

    /** Vrai si un service plein met en file au lieu de refuser. */
    public boolean enabled() {
        return settings != null;
    }

    /**
     * À appeler avant chaque changement de serveur d'un joueur.
     *
     * @param current serveur actuel, ou {@code null} à la connexion au réseau
     * @return vrai s'il faut annuler le changement : le joueur est en file et en est averti
     */
    public boolean hold(String uuid, String name, String current, String target, Router.Permissions perms) {
        QueueSettings s = settings;
        ServiceInfo service = bridge.registry().get(target);
        long now = System.currentTimeMillis();
        Long pass = passes.get(uuid + " " + target);
        if (pass != null && now - pass < SEND_MS) {
            return false;
        }
        if (s == null || current == null || current.equals(target) || service == null || !service.isServer()
                || service.fallback && !isWaitingRoom(bridge.registry().get(current)) || service.maintenance || service.task == null) {
            return false;
        }
        Wait w = waiting.get(uuid);
        if (w != null && target.equals(w.service) && now - w.sentAt < SEND_MS) {
            return false;
        }
        int size = bridge.party().size(uuid);
        boolean full = service.maxPlayers > 0 && service.onlinePlayers + Math.min(size, service.maxPlayers) > service.maxPlayers;
        if (!full && !queuedTasks.contains(service.task) || perms.has("ksmc.queue.bypass")) {
            return false;
        }
        if (w == null || !service.task.equals(w.info.task)) {
            w = add(uuid, name, service.task, perms, now);
            w.info.size = size;
            platform.messagePlayer(uuid, "&eServeur complet : tu es dans la file d'attente de &f" + service.task + "&e.");
        } else {
            platform.messagePlayer(uuid, status(w));
        }
        return true;
    }

    private Wait add(String uuid, String name, String task, Router.Permissions perms, long now) {
        if (waiting.isEmpty()) {
            lastReply = now;
        }
        Wait w = new Wait();
        w.info.uuid = uuid;
        w.info.name = name;
        w.info.task = task;
        w.info.since = now;
        w.info.priority = perms.has("ksmc.queue.priority");
        waiting.put(uuid, w);
        return w;
    }

    /** Laisse passer une fois ce joueur vers {@code service} : sa place a été comptée avec son groupe. */
    void allow(String uuid, String service) {
        final long now = System.currentTimeMillis();
        for (Map.Entry<String, Long> e : passes.entrySet()) {
            if (now - e.getValue() > SEND_MS) {
                passes.remove(e.getKey());
            }
        }
        passes.put(uuid + " " + service, now);
    }

    /** Vrai pour un service de la salle d'attente ({@code waitingTask}). */
    boolean isWaitingRoom(ServiceInfo s) {
        QueueSettings q = settings;
        return q != null && s != null && q.waitingTask != null && q.waitingTask.equals(s.task);
    }

    /**
     * Connexion au réseau : où envoyer le joueur quand {@code chosen} est plein ou a déjà une file. Un autre lobby qui a de la place, sinon
     * la salle d'attente, sinon {@code chosen}.
     */
    ServiceInfo entrance(String uuid, String name, ServiceInfo chosen, Router.Permissions perms) {
        QueueSettings s = settings;
        if (s == null || s.waitingTask == null || uuid == null || chosen == null || open(s, chosen) || perms.has("ksmc.queue.bypass")) {
            return chosen;
        }
        List<ServiceInfo> lobbies = new ArrayList<ServiceInfo>();
        List<ServiceInfo> rooms = new ArrayList<ServiceInfo>();
        for (ServiceInfo i : bridge.registry().all()) {
            if (open(s, i)) {
                (isWaitingRoom(i) ? rooms : lobbies).add(i);
            }
        }
        ServiceInfo other = Router.fallback(lobbies, perms, null);
        if (other != null) {
            return other;
        }
        ServiceInfo room = Router.leastFilled(rooms, s.waitingTask);
        if (room == null) {
            return chosen;
        }
        add(uuid, name, chosen.task, perms, System.currentTimeMillis()).entrance = true;
        return room;
    }

    private boolean open(QueueSettings s, ServiceInfo i) {
        return s.free(i) > 0 && !queuedTasks.contains(i.task);
    }

    /** Module désactivé : personne ne reste dans la salle d'attente. */
    private void release() {
        for (Wait w : waiting.values()) {
            ServiceInfo lobby = w.entrance ? Router.leastFilled(bridge.registry().all(), w.info.task) : null;
            if (lobby != null) {
                platform.sendPlayer(w.info.uuid, lobby.name);
            }
        }
        waiting.clear();
    }

    /** Le joueur est arrivé sur un serveur : fin de l'attente, sauf au lobby ou dans la salle d'attente. */
    void switched(String uuid, String server) {
        Wait w = waiting.get(uuid);
        ServiceInfo s = w == null ? null : bridge.registry().get(server);
        if (s != null && (w.info.task.equals(s.task) || !s.fallback && !isWaitingRoom(s))) {
            waiting.remove(uuid);
        }
    }

    void disconnected(String uuid) {
        waiting.remove(uuid);
    }

    /** {@code /queue} et {@code /queue leave}. @param uuid {@code null} pour la console */
    List<String> execute(String uuid, String[] args) {
        if (uuid == null) {
            return Collections.singletonList("&eJoueurs en attente sur ce proxy : " + waiting.size() + ".");
        }
        if (args.length > 0 && "leave".equalsIgnoreCase(args[0])) {
            Wait w = waiting.get(uuid);
            if (w != null && w.entrance) {
                return Collections.singletonList("&eTu attends l'entrée du réseau : déconnecte-toi pour abandonner.");
            }
            return Collections.singletonList(waiting.remove(uuid) == null ? "&eTu n'es dans aucune file."
                    : "&aTu as quitté la file d'attente.");
        }
        Wait w = waiting.get(uuid);
        return Collections.singletonList(w == null ? "&eTu n'es dans aucune file." : status(w));
    }

    private String status(Wait w) {
        QueueSettings s = settings;
        if (w.position == 0 || s == null) {
            return "&eFile d'attente de &f" + w.info.task + "&e : position en cours de calcul.";
        }
        return s.positionMessage.replace("{task}", w.info.task).replace("{position}", String.valueOf(w.position))
                .replace("{size}", String.valueOf(w.size));
    }

    /** Annonce les joueurs en attente et applique la réponse ; appelée toutes les {@value #POLL_SECONDS} s. */
    void poll() {
        NatsMessaging m = bridge.messaging();
        if (m == null || waiting.isEmpty() && !announced) {
            return;
        }
        announced = !waiting.isEmpty(); // une dernière liste, vide, libère aussitôt la place des suivants
        QueueRequest q = new QueueRequest();
        for (Wait w : waiting.values()) {
            q.waiting.add(w.info);
        }
        String subject = BridgeSubjects.moduleRequest(bridge.env().namespace, QueueSettings.MODULE, bridge.env().service);
        m.connection().requestWithTimeout(Origin.request(subject, Wire.toJson(q)), Duration.ofSeconds(POLL_SECONDS))
                .thenAccept(new java.util.function.Consumer<io.nats.client.Message>() {
                    public void accept(io.nats.client.Message reply) {
                        if (!reply.isStatusMessage()) {
                            received(Wire.fromJson(new String(reply.getData(), UTF8), QueueReply.class));
                        }
                    }
                });
        if (System.currentTimeMillis() - lastReply > SILENCE_MS) {
            decideAlone();
        }
    }

    private void received(QueueReply reply) {
        if (reply == null) {
            return;
        }
        long now = System.currentTimeMillis();
        lastReply = now;
        for (Map.Entry<String, QueueReply.Ticket> e : reply.tickets.entrySet()) {
            Wait w = waiting.get(e.getKey());
            QueueReply.Ticket t = e.getValue();
            if (w == null) {
                continue;
            }
            w.position = t.position;
            w.size = t.size;
            if (t.service != null) {
                send(w, t.service);
            } else if (t.position != w.notifiedPosition && now - w.notifiedAt > NOTICE_MS) {
                w.notifiedPosition = t.position;
                w.notifiedAt = now;
                platform.messagePlayer(w.info.uuid, status(w));
            }
        }
    }

    /** Module muet : remplir les places visibles dans le registre, dans l'ordre local, sans bloquer personne. */
    private void decideAlone() {
        QueueSettings s = settings;
        if (s == null) {
            return;
        }
        List<Wait> order = new ArrayList<Wait>(waiting.values());
        Collections.sort(order, new Comparator<Wait>() {
            public int compare(Wait a, Wait b) {
                return a.info.priority != b.info.priority ? (a.info.priority ? -1 : 1) : Long.compare(a.info.since, b.info.since);
            }
        });
        long now = System.currentTimeMillis();
        Map<String, Integer> taken = new HashMap<String, Integer>();
        for (Wait w : order) {
            if (w.service != null && now - w.sentAt < SEND_MS) {
                taken.merge(w.service, w.info.size, Integer::sum);
            }
        }
        for (Wait w : order) {
            if (w.service != null && now - w.sentAt < SEND_MS) {
                continue;
            }
            for (ServiceInfo info : bridge.registry().byTask(w.info.task)) {
                int used = taken.containsKey(info.name) ? taken.get(info.name) : 0;
                if (s.free(info) - used >= Math.min(w.info.size, Math.max(1, info.maxPlayers))) {
                    taken.put(info.name, used + w.info.size);
                    send(w, info.name);
                    break;
                }
            }
        }
    }

    private void send(Wait w, String service) {
        if (++w.attempts > MAX_ATTEMPTS && !w.entrance) {
            waiting.remove(w.info.uuid);
            platform.messagePlayer(w.info.uuid, "&cConnexion impossible à " + w.info.task + " : tu as quitté la file d'attente.");
            return;
        }
        w.service = service;
        w.sentAt = System.currentTimeMillis();
        QueueSettings s = settings;
        if (s != null) {
            platform.messagePlayer(w.info.uuid, s.sendingMessage.replace("{service}", service).replace("{task}", w.info.task));
        }
        platform.sendPlayer(w.info.uuid, service);
    }
}
