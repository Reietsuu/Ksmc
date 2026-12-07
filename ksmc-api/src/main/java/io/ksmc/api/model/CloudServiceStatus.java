package io.ksmc.api.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.LinkedHashMap;
import java.util.Map;

@JsonInclude(JsonInclude.Include.NON_NULL)
public class CloudServiceStatus extends KsmcStatus {
    public enum Phase { Pending, Preparing, Starting, Running, Stopping, Stopped, Failed }

    public Phase phase;
    /** Raison courte (CamelCase) de la phase, ex. {@code SoftwareResolutionFailed}. */
    public String reason;
    public String message;
    public String podName;
    /** {@code ip:port} joignable dans le cluster. */
    public String address;
    /** Version effective du logiciel après résolution ({@code latest} → numéro). */
    public String softwareVersion;
    public Integer onlinePlayers;
    public Integer maxPlayers;
    /** Affichage {@code en ligne/max} pour kubectl. */
    public String players;
    public String motd;
    /** État personnalisé défini par les plugins (ex. LOBBY, INGAME). */
    public String state;
    public Double tps;
    /** JVM du serveur (bridge) : tas utilisé et maximal (octets), collectes GC et leur durée cumulée. */
    public Long heapUsedBytes;
    public Long heapMaxBytes;
    public Long gcCount;
    public Long gcTimeMillis;
    public String startedAt;
    public String readyAt;
    public String lastPlayerAt;
    /** Redémarrages effectués par la politique de redémarrage du service. */
    public Integer restartCount;
    /** Fin du dernier process (pour le délai entre redémarrages). */
    public String lastExitAt;
    /** Version Java et image runtime utilisées. */
    public Integer javaVersion;
    public String image;
    /** Propriétés libres définies par les plugins via le bridge. */
    public Map<String, String> properties = new LinkedHashMap<>();
}
