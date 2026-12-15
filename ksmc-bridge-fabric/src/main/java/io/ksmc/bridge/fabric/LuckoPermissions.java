package io.ksmc.bridge.fabric;

import io.ksmc.bridge.NetworkPermissions;
import io.ksmc.bridge.vanilla.CommandPermissions;
import java.util.concurrent.CompletableFuture;
import me.lucko.fabric.api.permissions.v0.OfflinePermissionCheckEvent;
import me.lucko.fabric.api.permissions.v0.PermissionCheckEvent;
import net.fabricmc.fabric.api.util.TriState;

/** Permissions du réseau pour les mods qui utilisent {@code fabric-permissions-api}, l'API de LuckPerms. */
final class LuckoPermissions {
    private LuckoPermissions() {
    }

    static void register(CommandPermissions commands, NetworkPermissions network) {
        PermissionCheckEvent.EVENT.register((source, permission) -> TriState.of(commands.check(source, permission)));
        OfflinePermissionCheckEvent.EVENT.register((uuid, permission) ->
                CompletableFuture.completedFuture(TriState.of(network.check(uuid.toString(), permission))));
    }
}
