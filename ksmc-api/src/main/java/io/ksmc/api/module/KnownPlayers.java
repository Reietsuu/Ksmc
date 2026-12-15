package io.ksmc.api.module;

import io.ksmc.wire.Wire;
import io.ksmc.wire.bridge.BridgeSubjects;
import io.ksmc.wire.bridge.PlayerInfo;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** Joueurs vus sur le réseau depuis le démarrage du module, pour désigner un joueur par son nom. */
public final class KnownPlayers {
    private static final int MAX = 50_000;

    private final Map<String, PlayerInfo> byName = Collections.synchronizedMap(new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, PlayerInfo> eldest) {
            return size() > MAX;
        }
    });

    /** À appeler une fois la messagerie disponible. */
    public void watch(ModuleContext ctx) {
        ctx.kv(BridgeSubjects.PLAYERS_BUCKET).watchWithCurrent(">", e -> {
            PlayerInfo p = e.valueAsString() == null ? null : Wire.fromJson(e.valueAsString(), PlayerInfo.class);
            if (p != null && p.uuid != null && p.name != null) {
                byName.put(p.name.toLowerCase(Locale.ROOT), p);
            }
        });
    }

    /** Joueur de ce nom (casse ignorée), ou {@code null}. */
    public PlayerInfo byName(String name) {
        return byName.get(name.toLowerCase(Locale.ROOT));
    }

    /** Nom de ce joueur, ou {@code null} s'il n'a pas été vu. */
    public String nameOf(String uuid) {
        synchronized (byName) {
            return byName.values().stream().filter(p -> uuid.equals(p.uuid)).map(p -> p.name).findFirst().orElse(null);
        }
    }
}
