package io.ksmc.wire.sanctions;

/** Bannissement ou mute d'un joueur, tel que conservé dans l'historique. Dates en millisecondes. */
public class Sanction {
    public enum Type { BAN, MUTE }

    public String id;
    public Type type;
    public String uuid;
    /** Dernier nom connu, pour l'affichage et la recherche ; la sanction vise l'UUID. */
    public String player;
    public String reason;
    public String issuer;
    public long createdAt;
    /** 0 : définitif. */
    public long expiresAt;
    /** 0 : jamais levée. */
    public long revokedAt;
    public String revokedBy;

    public boolean activeAt(long now) {
        return revokedAt == 0 && (expiresAt == 0 || now < expiresAt);
    }
}
