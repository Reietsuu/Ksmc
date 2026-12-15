package io.ksmc.wire.bridge;

/** Sujets et buckets propres au bridge. */
public final class BridgeSubjects {
    public static final String SERVICES_BUCKET = "services";
    public static final String PLAYERS_BUCKET = "players";

    private BridgeSubjects() {
    }

    public static String report(String ns, String service) {
        return "ksmc." + ns + ".report." + service;
    }

    public static String reports(String ns) {
        return "ksmc." + ns + ".report.*";
    }

    /** Événement joueur publié par {@code proxy} : {@code login}, {@code switch}, {@code disconnect}. */
    public static String playerEvent(String ns, String proxy, String type) {
        return "ksmc." + ns + ".pev." + proxy + "." + type;
    }

    /** Forme utilisée jusqu'à la v0.2 par les proxies qui tournent encore après une mise à jour (compte partagé). */
    public static String legacyPlayerEvent(String ns, String type) {
        return "ksmc." + ns + ".pev." + type;
    }

    public static String playerEvents(String ns) {
        return "ksmc." + ns + ".pev.>";
    }

    /** Annonce à tous les joueurs de tous les proxies (texte brut, codes {@code &}). */
    public static String broadcast(String ns) {
        return "ksmc." + ns + ".proxy.broadcast";
    }

    /** Demande de {@code service} à un module : NATS n'autorise que ce service à y publier. */
    public static String moduleRequest(String ns, String module, String service) {
        return "ksmc." + ns + ".mreq." + module + "." + service;
    }

    /** Actions joueurs à destination d'un proxy ou d'un serveur. */
    public static String playerRpc(String ns, String component) {
        return "ksmc." + ns + ".rpc.player." + component;
    }
}
