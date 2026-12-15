package io.ksmc.bridge.bukkit;

import io.ksmc.bridge.NetworkPermissions;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.permissions.PermissibleBase;
import org.bukkit.permissions.Permission;
import org.bukkit.permissions.PermissionAttachment;
import org.bukkit.permissions.PermissionAttachmentInfo;
import org.bukkit.plugin.Plugin;

/**
 * Applique les permissions du réseau aux joueurs d'un serveur Bukkit. L'API ne connaît pas les jokers : l'objet
 * {@code perm} du joueur (présent de la 1.8.8 aux versions actuelles) est remplacé par un relais qui interroge le réseau,
 * puis l'objet d'origine (opérateurs, défauts des plugins, attachements).
 */
final class BukkitPermissions implements Listener {
    private final NetworkPermissions network;
    private final Logger logger;
    private volatile boolean unsupported;

    BukkitPermissions(NetworkPermissions network, Logger logger) {
        this.network = network;
        this.logger = logger;
    }

    /** Vérifie dès le démarrage que cette version du serveur convient, plutôt qu'à l'arrivée du premier joueur. */
    void selfCheck(org.bukkit.Server server) {
        try {
            field(Class.forName(server.getClass().getPackage().getName() + ".entity.CraftPlayer"));
            logger.info("[ksmc] permissions du réseau prises en charge");
        } catch (ReflectiveOperationException e) {
            unsupported(e);
        } catch (RuntimeException e) {
            unsupported(e);
        }
    }

    /**
     * À l'entrée en jeu, avant les autres plugins. {@code PlayerLoginEvent} serait plus tôt, mais l'écouter désactive des
     * fonctions des Paper récents.
     */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent event) {
        install(event.getPlayer());
        if (!network.resolver().isEmpty()) {
            refreshCommands(event.getPlayer());
        }
    }

    void install(Player player) {
        if (unsupported) {
            return;
        }
        try {
            Field field = field(player.getClass());
            PermissibleBase current = (PermissibleBase) field.get(player);
            if (!(current instanceof Relay)) {
                field.set(player, new Relay(player, current, network));
            }
        } catch (ReflectiveOperationException e) {
            unsupported(e);
        } catch (RuntimeException e) {
            unsupported(e);
        }
    }

    void uninstall(Player player) {
        if (unsupported) {
            return;
        }
        try {
            Field field = field(player.getClass());
            Object current = field.get(player);
            if (current instanceof Relay) {
                field.set(player, ((Relay) current).original);
            }
        } catch (ReflectiveOperationException e) {
            unsupported(e);
        } catch (RuntimeException e) {
            unsupported(e);
        }
    }

    private void unsupported(Exception e) {
        unsupported = true;
        logger.log(Level.WARNING, "[ksmc] permissions du réseau non appliquées sur cette version du serveur", e);
    }

    private static Field field(Class<?> player) throws NoSuchFieldException {
        for (Class<?> c = player; c != null; c = c.getSuperclass()) {
            try {
                Field f = c.getDeclaredField("perm");
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException parent) {
                // déclaré plus haut (CraftHumanEntity)
            }
        }
        throw new NoSuchFieldException("perm (" + player.getName() + ")");
    }

    /** Commandes proposées au client (1.13 et plus récent) : recalculées d'après les nouveaux droits. */
    void refreshCommands(Player player) {
        try {
            Method update = Player.class.getMethod("updateCommands");
            update.invoke(player);
        } catch (ReflectiveOperationException olderServer) {
            // 1.12 et avant : le client ne connaît pas la liste des commandes
        }
    }

    static final class Relay extends PermissibleBase {
        private final PermissibleBase original;
        private final NetworkPermissions network;
        private final String uuid;

        Relay(Player player, PermissibleBase original, NetworkPermissions network) {
            super(player);
            this.original = original;
            this.network = network;
            this.uuid = player.getUniqueId().toString();
        }

        @Override
        public boolean hasPermission(String name) {
            Boolean b = network.check(uuid, name);
            return b == null ? original.hasPermission(name) : b;
        }

        @Override
        public boolean hasPermission(Permission permission) {
            Boolean b = network.check(uuid, permission.getName());
            return b == null ? original.hasPermission(permission) : b;
        }

        @Override
        public boolean isPermissionSet(String name) {
            return network.check(uuid, name) != null || original.isPermissionSet(name);
        }

        @Override
        public boolean isPermissionSet(Permission permission) {
            return isPermissionSet(permission.getName());
        }

        @Override
        public boolean isOp() {
            return original == null ? super.isOp() : original.isOp();
        }

        @Override
        public void setOp(boolean value) {
            original.setOp(value);
        }

        @Override
        public PermissionAttachment addAttachment(Plugin plugin) {
            return original.addAttachment(plugin);
        }

        @Override
        public PermissionAttachment addAttachment(Plugin plugin, int ticks) {
            return original.addAttachment(plugin, ticks);
        }

        @Override
        public PermissionAttachment addAttachment(Plugin plugin, String name, boolean value) {
            return original.addAttachment(plugin, name, value);
        }

        @Override
        public PermissionAttachment addAttachment(Plugin plugin, String name, boolean value, int ticks) {
            return original.addAttachment(plugin, name, value, ticks);
        }

        @Override
        public void removeAttachment(PermissionAttachment attachment) {
            original.removeAttachment(attachment);
        }

        /** Appelée aussi par le constructeur parent, avant que {@code original} soit connu. */
        @Override
        public void recalculatePermissions() {
            if (original != null) {
                original.recalculatePermissions();
            }
        }

        @Override
        public void clearPermissions() {
            if (original != null) {
                original.clearPermissions();
            }
        }

        @Override
        public Set<PermissionAttachmentInfo> getEffectivePermissions() {
            return original.getEffectivePermissions();
        }
    }
}
