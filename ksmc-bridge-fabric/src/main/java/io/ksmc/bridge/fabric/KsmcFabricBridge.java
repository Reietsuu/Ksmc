package io.ksmc.bridge.fabric;

import io.ksmc.bridge.BridgeEnv;
import io.ksmc.bridge.KsmcBridge;
import io.ksmc.bridge.vanilla.CommandPermissions;
import io.ksmc.bridge.vanilla.MinecraftPlatform;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.message.v1.ServerMessageEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.resources.Identifier;

/** Bridge Ksmc pour les serveurs Fabric. */
public final class KsmcFabricBridge implements DedicatedServerModInitializer {
    @Override
    public void onInitializeServer() {
        MinecraftPlatform platform = new MinecraftPlatform("fabric");
        KsmcBridge bridge = new KsmcBridge(BridgeEnv.fromSystem(), platform);
        CommandPermissions commands = new CommandPermissions(bridge.permissions());
        // classes séparées : chargées seulement si l'API correspondante est installée
        if (FabricLoader.getInstance().isModLoaded("fabric-permission-api-v1")) {
            OfficialPermissions.register(bridge.permissions());
        }
        if (FabricLoader.getInstance().isModLoaded("fabric-permissions-api-v0")) {
            LuckoPermissions.register(commands, bridge.permissions());
        }
        // après les commandes des autres mods, au démarrage et à chaque /reload
        Identifier last = Identifier.fromNamespaceAndPath("ksmc", "last");
        CommandRegistrationCallback.EVENT.addPhaseOrdering(Event.DEFAULT_PHASE, last);
        CommandRegistrationCallback.EVENT.register(last, (dispatcher, context, selection) -> commands.install(dispatcher));
        ServerLifecycleEvents.END_DATA_PACK_RELOAD.register((server, resources, success) -> commands.refresh(server));
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            platform.setServer(server, commands);
            bridge.start();
        });
        ServerMessageEvents.ALLOW_CHAT_MESSAGE.register((message, sender, type) -> {
            String uuid = sender.getUUID().toString();
            return allowed(platform, uuid, bridge.sanctions().muteMessage(uuid));
        });
        // /me et /say ; Fabric n'a pas d'événement pour /msg
        ServerMessageEvents.ALLOW_COMMAND_MESSAGE.register((message, source, type) -> {
            String uuid = source.getPlayer() == null ? null : source.getPlayer().getUUID().toString();
            return uuid == null || allowed(platform, uuid, bridge.sanctions().muteMessage(uuid));
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> bridge.close());
    }

    private static boolean allowed(MinecraftPlatform platform, String uuid, String refusal) {
        if (refusal != null) {
            platform.messagePlayer(uuid, refusal);
        }
        return refusal == null;
    }
}
