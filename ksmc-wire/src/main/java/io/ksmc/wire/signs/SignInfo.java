package io.ksmc.wire.signs;

import java.math.BigInteger;
import java.nio.charset.Charset;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/** Panneau de connexion (bucket KV {@code signs}, clé {@code sign.<id>}). */
public class SignInfo {
    /** Déduit de la position : un seul panneau par bloc. */
    public String id;
    /** Task des serveurs où se trouve le panneau. */
    public String task;
    public String world;
    public int x;
    public int y;
    public int z;
    /** Task dont les services sont affichés. */
    public String target;
    public long createdAt;

    public SignInfo() {
    }

    public SignInfo(String task, String world, int x, int y, int z, String target) {
        this.task = task;
        this.world = world;
        this.x = x;
        this.y = y;
        this.z = z;
        this.target = target;
        this.id = id(task, world, x, y, z);
    }

    /** 12 caractères hexadécimaux, valables dans une clé NATS quel que soit le nom du monde. */
    public static String id(String task, String world, int x, int y, int z) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest((task + "\n" + world + "\n" + x + "\n" + y + "\n" + z).getBytes(Charset.forName("UTF-8")));
            return String.format("%064x", new BigInteger(1, hash)).substring(0, 12);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
