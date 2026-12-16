package io.ksmc.wire.sanctions;

/** Signalement d'un joueur par un autre. Dates en millisecondes. */
public class Report {
    public String id;
    public String uuid;
    public String player;
    public String reason;
    /** Serveur où se trouvait l'auteur du signalement. */
    public String server;
    public String reporterUuid;
    public String reporter;
    public long createdAt;
    /** 0 : à traiter. */
    public long closedAt;
    public String closedBy;
}
