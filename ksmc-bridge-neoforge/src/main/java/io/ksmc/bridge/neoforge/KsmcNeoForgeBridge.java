package io.ksmc.bridge.neoforge;

import io.ksmc.bridge.BridgeEnv;
import io.ksmc.bridge.KsmcBridge;
import io.ksmc.bridge.vanilla.CommandPermissions;
import io.ksmc.bridge.vanilla.MinecraftPlatform;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.common.Mod;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.ICancellableEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.CommandEvent;
import net.neoforged.neoforge.event.OnDatapackSyncEvent;
import net.neoforged.neoforge.event.ServerChatEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.server.permission.events.PermissionGatherEvent;

/** Bridge Ksmc pour les serveurs NeoForge. */
@Mod(value = "ksmcbridge", dist = Dist.DEDICATED_SERVER)
public final class KsmcNeoForgeBridge {
    private final MinecraftPlatform platform = new MinecraftPlatform("neoforge");
    private final KsmcBridge bridge = new KsmcBridge(BridgeEnv.fromSystem(), platform);
    private final CommandPermissions commands = new CommandPermissions(bridge.permissions());

    public KsmcNeoForgeBridge() {
        NeoForge.EVENT_BUS.addListener((ServerStartedEvent e) -> {
            platform.setServer(e.getServer(), commands);
            bridge.start();
        });
        // /reload recrée les commandes ; NeoForge les renvoie ensuite lui-même aux joueurs
        NeoForge.EVENT_BUS.addListener((OnDatapackSyncEvent e) -> {
            if (e.getPlayer() == null) {
                commands.install(e.getPlayerList().getServer());
            }
        });
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST,
                (PermissionGatherEvent.Handler e) -> NetworkPermissionHandler.register(e, bridge.permissions()));
        NeoForge.EVENT_BUS.addListener((ServerStoppingEvent e) -> bridge.close());
        NeoForge.EVENT_BUS.addListener((ServerChatEvent e) -> {
            String uuid = e.getPlayer().getUUID().toString();
            refuse(e, uuid, bridge.sanctions().muteMessage(uuid));
        });
        NeoForge.EVENT_BUS.addListener((CommandEvent e) -> {
            var player = e.getParseResults().getContext().getSource().getPlayer();
            if (player != null) {
                String uuid = player.getUUID().toString();
                refuse(e, uuid, bridge.sanctions().mutedCommand(uuid, e.getParseResults().getReader().getString()));
            }
        });
    }

    private void refuse(ICancellableEvent event, String uuid, String refusal) {
        if (refusal != null) {
            event.setCanceled(true);
            platform.messagePlayer(uuid, refusal);
        }
    }
}
