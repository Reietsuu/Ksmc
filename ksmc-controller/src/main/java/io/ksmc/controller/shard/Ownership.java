package io.ksmc.controller.shard;

/** Répartition du travail entre controllers actifs : ce réplica traite-t-il cette ressource ? */
@FunctionalInterface
public interface Ownership {
    /** Un seul controller : il traite tout. */
    Ownership ALL = key -> true;

    /** @param key type et nom de la ressource, ex. {@code CloudService/lobby-1} */
    boolean owns(String key);

    static String key(String kind, String name) {
        return kind + "/" + name;
    }
}
