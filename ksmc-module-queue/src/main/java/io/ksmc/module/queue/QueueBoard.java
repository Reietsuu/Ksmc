package io.ksmc.module.queue;

import io.ksmc.wire.bridge.ServiceInfo;
import io.ksmc.wire.queue.QueueReply;
import io.ksmc.wire.queue.QueueRequest;
import io.ksmc.wire.queue.QueueRequest.Waiting;
import io.ksmc.wire.queue.QueueSettings;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.LongSupplier;

/**
 * Arbitre de la file : réunit les joueurs en attente annoncés par les proxies et attribue les places. Ne garde rien de durable : un
 * controller qui démarre retrouve la file à la demande suivante de chaque proxy.
 */
final class QueueBoard {
    /** Un proxy muet plus longtemps perd ses joueurs en attente. */
    static final long PROXY_TIMEOUT_MS = 10_000;
    /** Une place accordée reste comptée ce temps : le nombre de joueurs d'un service a jusqu'à 5 s de retard. */
    static final long GRANT_MS = 10_000;

    private record Batch(long at, List<Waiting> waiting) {
    }

    private record Grant(long at, String service, int size) {
    }

    private final LongSupplier clock;
    private final Map<String, ServiceInfo> services = new HashMap<>();
    private final Map<String, Batch> proxies = new HashMap<>();
    /** Par UUID, gardé après l'arrivée du joueur jusqu'à son terme. */
    private final Map<String, Grant> grants = new HashMap<>();
    private volatile QueueSettings settings = new QueueSettings();

    QueueBoard(LongSupplier clock) {
        this.clock = clock;
    }

    void settings(QueueSettings s) {
        settings = s;
    }

    /** @param info {@code null} : service disparu */
    synchronized void service(String name, ServiceInfo info) {
        if (info == null) {
            services.remove(name);
        } else {
            services.put(name, info);
        }
    }

    /** Remplace la liste de ce proxy et lui répond ; un départ n'est annoncé qu'une fois. */
    synchronized QueueReply update(String proxy, QueueRequest request) {
        long now = clock.getAsLong();
        List<Waiting> valid = new ArrayList<>();
        for (Waiting w : request.waiting) {
            if (w != null && w.uuid != null && w.task != null) {
                valid.add(w);
            }
        }
        proxies.put(proxy, new Batch(now, valid));
        QueueReply reply = new QueueReply();
        queues().forEach((task, queue) -> {
            Map<String, String> sent = grant(task, queue, proxy, now);
            for (int i = 0; i < queue.size(); i++) {
                Waiting w = queue.get(i);
                if (valid.contains(w)) {
                    QueueReply.Ticket t = new QueueReply.Ticket();
                    t.position = i + 1;
                    t.size = queue.size();
                    t.service = sent.get(w.uuid);
                    reply.tickets.put(w.uuid, t);
                }
            }
        });
        return reply;
    }

    /**
     * Attribue les places libres dans l'ordre de la file. Celle d'un joueur d'un autre proxy est seulement mise de côté : il la recevra à
     * la demande de son proxy.
     */
    private Map<String, String> grant(String task, List<Waiting> queue, String proxy, long now) {
        Map<String, Integer> free = new TreeMap<>();
        for (ServiceInfo s : services.values()) {
            if (task.equals(s.task)) {
                long reserved = grants.values().stream().filter(g -> g.service.equals(s.name)).mapToInt(Grant::size).sum();
                int left = (int) Math.max(0, settings.free(s) - reserved);
                if (left > 0) {
                    free.put(s.name, left);
                }
            }
        }
        Map<String, String> sent = new HashMap<>();
        for (Waiting w : queue) {
            if (grants.containsKey(w.uuid)) {
                continue;
            }
            if (free.isEmpty()) {
                break;
            }
            int size = size(w);
            // le service presque plein d'abord : les parties se remplissent
            String best = free.entrySet().stream().filter(e -> e.getValue() >= size).min(Map.Entry.comparingByValue())
                    .map(Map.Entry::getKey).orElse(null);
            if (best == null) {
                // groupe : le service le plus vide l'attend, sinon des joueurs seuls prendraient chaque place libérée
                free.remove(free.entrySet().stream().max(Map.Entry.comparingByValue()).orElseThrow().getKey());
                continue;
            }
            free.computeIfPresent(best, (k, left) -> left > size ? left - size : null);
            if (proxies.get(proxy).waiting.contains(w)) {
                grants.put(w.uuid, new Grant(now, best, size));
                sent.put(w.uuid, best);
            }
        }
        return sent;
    }

    /** Places voulues, sans dépasser le plus grand service de la task : un groupe trop grand attendrait sans fin. */
    private int size(Waiting w) {
        int largest = services.values().stream().filter(s -> w.task.equals(s.task))
                .mapToInt(s -> s.maxPlayers <= 0 ? Integer.MAX_VALUE : s.maxPlayers).max().orElse(1);
        return Math.max(1, Math.min(w.size, largest));
    }

    /** Files non vides, par task, dans l'ordre de passage. */
    synchronized Map<String, List<Waiting>> queues() {
        long now = clock.getAsLong();
        proxies.values().removeIf(b -> now - b.at > PROXY_TIMEOUT_MS);
        grants.values().removeIf(g -> now - g.at > GRANT_MS);
        Map<String, List<Waiting>> out = new TreeMap<>();
        proxies.values().forEach(b -> b.waiting.forEach(w -> out.computeIfAbsent(w.task, t -> new ArrayList<>()).add(w)));
        Comparator<Waiting> order = Comparator.comparing((Waiting w) -> !w.priority).thenComparingLong(w -> w.since)
                .thenComparing(w -> w.uuid);
        out.values().forEach(q -> q.sort(order));
        return out;
    }

    Set<String> waitingTasks() {
        return new TreeSet<>(queues().keySet());
    }
}
