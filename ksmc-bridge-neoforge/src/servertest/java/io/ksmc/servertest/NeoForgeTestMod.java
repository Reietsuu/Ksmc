package io.ksmc.servertest;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.server.permission.PermissionAPI;
import net.neoforged.neoforge.server.permission.events.PermissionGatherEvent;
import net.neoforged.neoforge.server.permission.nodes.PermissionNode;
import net.neoforged.neoforge.server.permission.nodes.PermissionTypes;

/** Déclare chaque permission deux fois, avec des valeurs par défaut opposées : deux réponses différentes = le réseau ne se prononce pas. */
@Mod("ksmctest")
public final class NeoForgeTestMod {
    private final Map<String, PermissionNode<Boolean>> allowed = new HashMap<>();
    private final Map<String, PermissionNode<Boolean>> denied = new HashMap<>();

    public NeoForgeTestMod() {
        for (String name : List.of("home", "secret", "other")) {
            allowed.put(name, new PermissionNode<>("ksmctest", "a." + name, PermissionTypes.BOOLEAN, (player, uuid, context) -> true));
            denied.put(name, new PermissionNode<>("ksmctest", "a." + name + ".x", PermissionTypes.BOOLEAN, (player, uuid, context) -> false));
        }
        NeoForge.EVENT_BUS.addListener((PermissionGatherEvent.Nodes e) -> {
            allowed.values().forEach(e::addNodes);
            denied.values().forEach(e::addNodes);
        });
        NeoForge.EVENT_BUS.addListener((ServerStartedEvent e) -> Scenario.start(e.getServer(), this::check));
    }

    private String check(ServerPlayer p, String name) {
        boolean first = PermissionAPI.getPermission(p, allowed.get(name));
        boolean second = PermissionAPI.getPermission(p, denied.get(name));
        boolean offline = PermissionAPI.getOfflinePermission(p.getUUID(), allowed.get(name));
        if (first != offline) {
            return "en ligne=" + first + " hors ligne=" + offline;
        }
        return first && !second ? Scenario.UNSET : String.valueOf(first);
    }
}
