package io.ksmc.bridge.neoforge;

import io.ksmc.bridge.NetworkPermissions;
import java.util.Collection;
import java.util.Set;
import java.util.UUID;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.common.ModConfigSpec;
import net.neoforged.neoforge.common.config.NeoForgeSyncedConfig;
import net.neoforged.neoforge.server.permission.events.PermissionGatherEvent;
import net.neoforged.neoforge.server.permission.handler.DefaultPermissionHandler;
import net.neoforged.neoforge.server.permission.handler.IPermissionHandler;
import net.neoforged.neoforge.server.permission.nodes.PermissionDynamicContext;
import net.neoforged.neoforge.server.permission.nodes.PermissionNode;
import net.neoforged.neoforge.server.permission.nodes.PermissionTypes;

/** Gestionnaire de permissions NeoForge qui interroge le réseau, puis la réponse par défaut du mod. */
final class NetworkPermissionHandler implements IPermissionHandler {
    static final Identifier ID = Identifier.fromNamespaceAndPath("ksmc", "network");

    private final NetworkPermissions network;
    private final DefaultPermissionHandler defaults;

    private NetworkPermissionHandler(NetworkPermissions network, Collection<PermissionNode<?>> nodes) {
        this.network = network;
        this.defaults = new DefaultPermissionHandler(nodes);
    }

    /** Choisi d'office (en mémoire), sauf si la configuration du serveur désigne un autre gestionnaire. */
    static void register(PermissionGatherEvent.Handler event, NetworkPermissions network) {
        event.addPermissionHandler(ID, nodes -> new NetworkPermissionHandler(network, nodes));
        ModConfigSpec.ConfigValue<String> selected = NeoForgeSyncedConfig.INSTANCE.permissionHandler;
        if (DefaultPermissionHandler.IDENTIFIER.toString().equals(selected.get())) {
            selected.set(ID.toString());
        }
    }

    @Override
    public Identifier getIdentifier() {
        return ID;
    }

    @Override
    public Set<PermissionNode<?>> getRegisteredNodes() {
        return defaults.getRegisteredNodes();
    }

    @Override
    public <T> T getPermission(ServerPlayer player, PermissionNode<T> node, PermissionDynamicContext<?>... context) {
        T value = network(player.getUUID(), node);
        return value == null ? defaults.getPermission(player, node, context) : value;
    }

    @Override
    public <T> T getOfflinePermission(UUID player, PermissionNode<T> node, PermissionDynamicContext<?>... context) {
        T value = network(player, node);
        return value == null ? defaults.getOfflinePermission(player, node, context) : value;
    }

    private <T> T network(UUID player, PermissionNode<T> node) {
        return node.getType() == PermissionTypes.BOOLEAN
                ? node.getType().typeToken().cast(network.check(player.toString(), node.getNodeName())) : null;
    }
}
