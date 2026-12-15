package io.ksmc.wire.permissions;

import java.util.ArrayList;
import java.util.List;

/** Groupe de permissions (bucket KV {@code permissions}, clé {@code group.<nom>}). */
public class PermissionGroup {
    public String name;
    /** Le groupe de plus haute priorité l'emporte. */
    public int priority;
    public String prefix;
    public String suffix;
    /** Groupe de tous les joueurs, même sans données enregistrées. */
    public boolean isDefault;
    /** Noms des groupes dont il hérite. */
    public List<String> inherits = new ArrayList<String>();
    public List<PermissionEntry> permissions = new ArrayList<PermissionEntry>();
}
