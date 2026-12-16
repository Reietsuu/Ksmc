package io.ksmc.wire.queue;

import io.ksmc.wire.bridge.ServiceInfo;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Réglages de la file d'attente lus par les bridges ; leur présence signale que le module est actif. */
public class QueueSettings {
    public static final String BUCKET = "queue";
    /** Nom du module dans les sujets de demande. */
    public static final String MODULE = "queue";
    public static final String SETTINGS_KEY = "settings";
    /** Préfixe des clés qui signalent une file non vide : {@code waiting.<task>}. */
    public static final String WAITING_KEY = "waiting.";

    public String positionMessage = "&eFile d'attente &f{task} &e: position &f{position}&e/{size} &7(/queue leave pour quitter)";
    public String sendingMessage = "&aUne place s'est libérée, direction &f{service}&a !";
    /** États dans lesquels un service ne prend plus de joueurs, même avec des places. */
    public List<String> closedStates = new ArrayList<String>(Arrays.asList("INGAME", "ENDING"));

    /** Task où patientent les joueurs qui arrivent sur le réseau quand tous les lobbies sont pleins ; {@code null} : pas de file à l'entrée. */
    public String waitingTask;

    /** Places libres de ce service pour la file : 0 s'il n'accepte personne. */
    public int free(ServiceInfo s) {
        if (!s.isServer() || !s.isRunning() || s.prepared || s.maintenance || s.state != null && closedStates.contains(s.state)) {
            return 0;
        }
        return s.maxPlayers <= 0 ? Integer.MAX_VALUE : Math.max(0, s.maxPlayers - s.onlinePlayers);
    }
}
