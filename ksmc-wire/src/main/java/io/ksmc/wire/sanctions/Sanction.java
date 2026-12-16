package io.ksmc.wire.sanctions;

/** Bannissement, mute ou avertissement d'un joueur, tel que conservé dans l'historique. Dates en millisecondes. */
public class Sanction {
    public enum Type {
        BAN, MUTE,
        /** Avertissement : sans effet sur le joueur, compté tant qu'il n'est pas expiré. */
        WARN
    }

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
