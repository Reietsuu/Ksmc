package io.ksmc.bridge.neoforge;

import io.ksmc.bridge.NetworkPermissions;
import java.util.Collection;
import java.util.Set;
import java.util.UUID;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.common.ModConfigSpec;
import net.neoforged.neoforge.server.permission.events.PermissionGatherEvent;
import net.neoforged.neoforge.server.permission.handler.DefaultPermissionHandler;
import net.neoforged.neoforge.server.permission.handler.IPermissionHandler;
import net.neoforged.neoforge.server.permission.nodes.PermissionDynamicContext;
import net.neoforged.neoforge.server.permission.nodes.PermissionNode;
import net.neoforged.neoforge.server.permission.nodes.PermissionTypes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Gestionnaire de permissions NeoForge qui interroge le réseau, puis la réponse par défaut du mod. */
final class NetworkPermissionHandler implements IPermissionHandler {
    private static final Logger LOG = LoggerFactory.getLogger("ksmc-bridge");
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
        try {
            ModConfigSpec.ConfigValue<String> selected = selectedHandler();
            if (DefaultPermissionHandler.IDENTIFIER.toString().equals(selected.get())) {
                selected.set(ID.toString());
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            LOG.warn("[ksmc] permissions du réseau non appliquées aux mods : choisir {} comme permissionHandler dans la configuration de NeoForge",
                    ID, e);
        }
    }

    /** Réglage {@code permissionHandler}. Par réflexion : sa classe a changé de nom dans NeoForge 26.3. */
    @SuppressWarnings("unchecked")
    private static ModConfigSpec.ConfigValue<String> selectedHandler() throws ReflectiveOperationException {
        Class<?> config;
        try {
            config = Class.forName("net.neoforged.neoforge.common.config.NeoForgeSyncedConfig");
        } catch (ClassNotFoundException e) {
            config = Class.forName("net.neoforged.neoforge.common.config.NeoForgeServerConfig");
        }
        return (ModConfigSpec.ConfigValue<String>) config.getField("permissionHandler").get(config.getField("INSTANCE").get(null));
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
