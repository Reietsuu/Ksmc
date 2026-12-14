package io.ksmc.wire.permissions;

/** Permission accordée ou refusée, éventuellement limitée à une task et dans le temps. */
public class PermissionEntry {
    /** En minuscules ; {@code a.b}, {@code a.*} ou {@code *}. */
    public String permission;
    /** Faux : refus explicite. */
    public boolean value = true;
    /** Task concernée, ou {@code null} : partout. */
    public String task;
    /** Échéance (epoch ms), 0 : sans limite. */
    public long expiresAt;

    public PermissionEntry() {
    }

    public PermissionEntry(String permission, boolean value, String task, long expiresAt) {
        this.permission = permission;
        this.value = value;
        this.task = task;
        this.expiresAt = expiresAt;
    }
}
