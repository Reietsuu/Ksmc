package io.ksmc.plugin;

import java.util.List;

/**
 * Permissions du réseau (module {@code permissions}), lues dans la mémoire locale : appels immédiats, depuis n'importe quel
 * thread. Sans le module, aucun groupe et {@link Result#UNDEFINED}. Pour vérifier un droit, préférer la méthode
 * {@code hasPermission} du serveur, qui tient aussi compte des opérateurs et des défauts des plugins.
 */
public interface Permissions {

    enum Result { ALLOWED, DENIED, UNDEFINED }

    Result check(String uuid, String permission);

    /** Groupes du joueur (directs, hérités et par défaut), du plus prioritaire au moins prioritaire. */
    List<String> groups(String uuid);

    /** Préfixe du groupe le plus prioritaire qui en définit un, ou chaîne vide. */
    String prefix(String uuid);

    /** Suffixe du groupe le plus prioritaire qui en définit un, ou chaîne vide. */
    String suffix(String uuid);
}
