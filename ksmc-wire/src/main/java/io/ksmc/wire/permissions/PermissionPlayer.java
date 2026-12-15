package io.ksmc.wire.permissions;

import java.util.ArrayList;
import java.util.List;

/** Permissions d'un joueur (bucket KV {@code permissions}, clé {@code player.<uuid>}). */
public class PermissionPlayer {

    /** Appartenance à un groupe. */
    public static class Membership {
        public String group;
        /** Échéance (epoch ms), 0 : sans limite. */
        public long expiresAt;

        public Membership() {
        }

        public Membership(String group, long expiresAt) {
            this.group = group;
            this.expiresAt = expiresAt;
        }
    }

    public String uuid;
    /** Dernier nom connu. */
    public String name;
    public List<Membership> groups = new ArrayList<Membership>();
    public List<PermissionEntry> permissions = new ArrayList<PermissionEntry>();
}
