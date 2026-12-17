package io.ksmc.bridge;

import java.util.List;

/**
 * Adaptateur d'une plateforme (Velocity, BungeeCord, Bukkit, Fabric, NeoForge). Les méthodes sans objet pour
 * une plateforme (ex. {@link #registerServer} sur un serveur de jeu) ne sont jamais appelées.
 */
public interface Platform {

    /** Joueur en ligne sur ce composant. */
    final class OnlinePlayer {
        public final String uuid;
        public final String name;
        /** Serveur actuel (proxy) ou {@code null}. */
        public final String server;
        public final int protocolVersion;

        public OnlinePlayer(String uuid, String name, String server, int protocolVersion) {
            this.uuid = uuid;
            this.name = name;
            this.server = server;
            this.protocolVersion = protocolVersion;
        }
    }

    String name();

    void log(String message);

    // --- Proxies ----------------------------------------------------------------------------------

    void registerServer(String name, String host, int port);

    void unregisterServer(String name);

    // --- Joueurs (proxies et serveurs) ------------------------------------------------------------

    List<OnlinePlayer> onlinePlayers();

    /** Envoie le joueur vers un serveur (proxies) ; faux si le joueur ou le serveur est inconnu. */
    boolean sendPlayer(String player, String server);

    boolean kickPlayer(String player, String reason);

    boolean messagePlayer(String player, String message);

    boolean titlePlayer(String player, String title, String subtitle);

    // --- État (serveurs et proxies) ---------------------------------------------------------------

    int maxPlayers();

    String motd();

    /** TPS actuels, ou {@code null} si indisponible. */
    Double tps();

    /** Les permissions du réseau ont changé (au plus une fois par seconde ; thread quelconque). */
    default void permissionsChanged() {
    }

    /**
     * Proxies : propose ou retire ces commandes d'un module, exécutées par {@link KsmcBridge#moduleCommand} (peut être rappelée avec la même
     * valeur).
     */
    default void moduleCommands(List<String> names, boolean enabled) {
    }

    /** Proxies : textes autour de la liste des joueurs de ce joueur ; {@code null} : les retirer. */
    default void tablistText(String player, String header, String footer) {
    }

    /**
     * Proxies : noms à afficher dans la liste de {@code viewer}, par UUID, où {@code {player}} est le nom du joueur ; {@code null} : rendre
     * les noms d'origine. Les lignes absentes de {@code names} ne sont pas touchées.
     */
    default void tablistNames(String viewer, java.util.Map<String, NetworkTablist.Entry> names, boolean sorted) {
    }

    /**
     * Proxies : joueurs des autres serveurs à ajouter à la liste de {@code viewer}, les plus importants d'abord. Remplace ceux de l'appel
     * précédent ; liste vide : les retirer.
     */
    default void tablistOthers(String viewer, List<NetworkTablist.Other> others, boolean sorted) {
    }

    /** Serveurs : tableau des scores de ce joueur ; {@code title} {@code null} : le retirer. */
    default void sidebar(String player, String title, List<String> lines) {
    }

    /** Proxies : vrai si ce joueur est en ligne ici et a cette permission. */
    default boolean hasPermission(String player, String permission) {
        return false;
    }

    /** Proxies : latence en millisecondes, ou -1. */
    default int ping(String player) {
        return -1;
    }

    // --- API plugins ------------------------------------------------------------------------------

    /** Exécute sur le thread principal du serveur (défaut : sur place, pour les plateformes sans thread principal). */
    default java.util.concurrent.Executor mainThread() {
        return new java.util.concurrent.Executor() {
            public void execute(Runnable command) {
                command.run();
            }
        };
    }
}
