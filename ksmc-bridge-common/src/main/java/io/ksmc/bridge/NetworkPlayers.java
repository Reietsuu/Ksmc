package io.ksmc.bridge;

import io.ksmc.wire.Wire;
import io.ksmc.wire.bridge.PlayerInfo;
import io.ksmc.wire.messaging.KeyValueApi;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * Copie locale du bucket {@code players}, tenue à jour par sa surveillance : relire tout le bucket à chaque connexion coûte une requête par
 * joueur en ligne. Le cloud n'annonce pas les entrées expirées ; elles sont donc écartées ici après le même délai.
 */
final class NetworkPlayers {
    /** Durée de vie d'une entrée sans rafraîchissement (TTL du bucket). */
    static final long TTL_SECONDS = 30;

    interface Ticker {
        long nanos();
    }

    private static final class Seen {
        final PlayerInfo info;
        final long at;

        Seen(PlayerInfo info, long at) {
            this.info = info;
            this.at = at;
        }
    }

    private final Map<String, Seen> entries = new ConcurrentHashMap<String, Seen>();
    private final Ticker ticker;

    NetworkPlayers(Ticker ticker) {
        this.ticker = ticker;
    }

    void apply(KeyValueApi.Entry entry) {
        PlayerInfo p = null;
        try {
            p = entry.value == null ? null : Wire.fromJson(entry.valueAsString(), PlayerInfo.class);
        } catch (RuntimeException unreadable) {
            // écartée, comme une absence
        }
        if (p == null) {
            entries.remove(entry.key);
        } else {
            p.uuid = entry.key;
            entries.put(entry.key, new Seen(p, ticker.nanos()));
        }
    }

    List<PlayerInfo> all() {
        long now = ticker.nanos();
        List<PlayerInfo> out = new ArrayList<PlayerInfo>(entries.size());
        for (Map.Entry<String, Seen> e : entries.entrySet()) {
            if (now - e.getValue().at > TimeUnit.SECONDS.toNanos(TTL_SECONDS)) {
                entries.remove(e.getKey(), e.getValue());
            } else {
                out.add(e.getValue().info);
            }
        }
        return out;
    }
}
