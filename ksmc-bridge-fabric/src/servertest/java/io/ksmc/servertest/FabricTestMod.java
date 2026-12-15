package io.ksmc.servertest;

import me.lucko.fabric.api.permissions.v0.Permissions;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.permission.v1.PermissionContextOwner;
import net.fabricmc.fabric.api.util.TriState;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;

/** Interroge les deux API de permissions de Fabric, qui doivent répondre la même chose. */
public final class FabricTestMod implements DedicatedServerModInitializer {
    @Override
    public void onInitializeServer() {
        ServerLifecycleEvents.SERVER_STARTED.register(server -> Scenario.start(server, FabricTestMod::check));
    }

    private static String check(ServerPlayer p, String name) {
        String online = text(Permissions.getPermissionValue(p, "ksmctest.a." + name));
        String offline = text(Permissions.getPermissionValue(p.getUUID(), "ksmctest.a." + name).join());
        // absente des premières versions 26.x
        String official = FabricLoader.getInstance().isModLoaded("fabric-permission-api-v1") ? Official.check(p, name) : online;
        return online.equals(offline) && online.equals(official) ? online
                : "officielle=" + official + " lucko=" + online + " hors ligne=" + offline;
    }

    private static String text(TriState state) {
        return state == TriState.DEFAULT ? Scenario.UNSET : String.valueOf(state.get());
    }

    private static final class Official {
        static String check(ServerPlayer p, String name) {
            return text(((PermissionContextOwner) p).checkPermission(Identifier.fromNamespaceAndPath("ksmctest", "a/" + name)));
        }
    }
}
