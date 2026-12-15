package io.ksmc.wire.sanctions;

/** Demande d'un proxy au module ; la réponse est un {@link Reply}. */
public class SanctionRequest {
    public enum Action { ADD, REVOKE, HISTORY }

    public Action action;
    public Sanction.Type type;
    /** Nom ou UUID. */
    public String player;
    /** Ex. {@code 7d} ; {@code null} : définitif. */
    public String duration;
    public String reason;
    public String issuer;

    /** {@code error} nul si la demande a abouti. */
    public static class Reply {
        public String error;
        /** ADD et REVOKE : la sanction concernée ; HISTORY : les plus récentes d'abord. */
        public java.util.List<Sanction> sanctions = new java.util.ArrayList<Sanction>();
    }
}
