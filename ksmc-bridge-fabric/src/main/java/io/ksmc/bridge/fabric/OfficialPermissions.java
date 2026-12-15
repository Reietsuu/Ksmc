package io.ksmc.bridge.fabric;

import io.ksmc.bridge.NetworkPermissions;
import net.fabricmc.fabric.api.permission.v1.PermissionContext;
import net.fabricmc.fabric.api.permission.v1.PermissionEvents;
import net.fabricmc.fabric.api.permission.v1.PermissionNode;
import net.minecraft.resources.Identifier;

/** Permissions du réseau pour les mods qui utilisent l'API officielle de Fabric ({@code mod:a/b} → {@code mod.a.b}). */
final class OfficialPermissions implements PermissionEvents.OnRequest {
    private final NetworkPermissions network;

    private OfficialPermissions(NetworkPermissions network) {
        this.network = network;
    }

    static void register(NetworkPermissions network) {
        PermissionEvents.ON_REQUEST.register(new OfficialPermissions(network));
    }

    /** {@code null} : le mod garde sa réponse par défaut. Le contexte désigne l'auteur d'une commande, même sous {@code /execute as}. */
    @Override
    public <T> T handlePermissionRequest(PermissionContext context, PermissionNode<T> node) {
        if (context.type() != PermissionContext.Type.PLAYER) {
            return null;
        }
        Boolean b = network.check(context.uuid().toString(), name(node.key()));
        if (b == null) {
            return null;
        }
        try {
            return node.cast(b);
        } catch (IllegalArgumentException notBoolean) {
            return null;
        }
    }

    static String name(Identifier id) {
        return id.getNamespace() + "." + id.getPath().replace('/', '.');
    }
}
