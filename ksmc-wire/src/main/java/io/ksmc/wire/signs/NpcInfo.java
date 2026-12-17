package io.ksmc.wire.signs;

/** PNJ de connexion (bucket KV {@code signs}, clé {@code npc.<id>}). */
public class NpcInfo {
    /** Déduit du bloc où il se tient : un seul PNJ par bloc. */
    public String id;
    /** Task des serveurs où se trouve le PNJ. */
    public String task;
    public String world;
    public double x;
    public double y;
    public double z;
    public float yaw;
    /** Nom Bukkit de l'entité, ex. {@code VILLAGER}. */
    public String type;
    /** {@code MANNEQUIN} seulement : pseudo du joueur dont il prend l'apparence, ou {@code null}. */
    public String skin;
    /** Task vers laquelle il envoie. */
    public String target;
    public long createdAt;

    /** Recalcule l'identifiant à partir de la position. */
    public String computeId() {
        return SignInfo.id(task, world, (int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z));
    }
}
