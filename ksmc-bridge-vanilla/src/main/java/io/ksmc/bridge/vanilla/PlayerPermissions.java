package io.ksmc.bridge.vanilla;

import java.util.UUID;
import net.minecraft.server.permissions.Permission;
import net.minecraft.server.permissions.PermissionSet;

/**
 * Droits d'un joueur, avec son identité. Minecraft transmet cet objet tel quel à la commande tapée, même sous {@code /execute as} ;
 * quand il élargit les droits (panneau, fonction), l'union perd l'identité et le réseau ne se prononce plus.
 */
public record PlayerPermissions(UUID player, PermissionSet original) implements PermissionSet {
    @Override
    public boolean hasPermission(Permission permission) {
        return original.hasPermission(permission);
    }
}
