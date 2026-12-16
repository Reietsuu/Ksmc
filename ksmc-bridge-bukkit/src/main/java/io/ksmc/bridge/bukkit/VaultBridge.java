package io.ksmc.bridge.bukkit;

import io.ksmc.wire.permissions.PermissionGroup;
import io.ksmc.wire.permissions.PermissionResolver;
import java.util.ArrayList;
import java.util.List;
import net.milkbowl.vault.chat.Chat;
import net.milkbowl.vault.permission.Permission;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.ServicePriority;

/**
 * Groupes, préfixes et suffixes du réseau pour les plugins qui passent par Vault. Lecture seule : les modifications se font par
 * Ksmc. Classe chargée seulement si Vault est installé.
 */
@SuppressWarnings("deprecation") // Vault impose encore ses méthodes par nom de joueur
final class VaultBridge {
    private final Plugin plugin;
    private final PermissionResolver resolver;
    private Groups groups;
    private Names names;

    VaultBridge(Plugin plugin, PermissionResolver resolver) {
        this.plugin = plugin;
        this.resolver = resolver;
    }

    /** Se déclare à Vault dès que le réseau a des groupes, se retire s'il n'en a plus (thread principal). */
    void update() {
        if (groups == null && !resolver.isEmpty()) {
            groups = new Groups(plugin, resolver);
            names = new Names(groups, resolver);
            plugin.getServer().getServicesManager().register(Permission.class, groups, plugin, ServicePriority.High);
            plugin.getServer().getServicesManager().register(Chat.class, names, plugin, ServicePriority.High);
            plugin.getLogger().info("[ksmc] groupes et préfixes du réseau disponibles par Vault");
        } else if (groups != null && resolver.isEmpty()) {
            plugin.getServer().getServicesManager().unregister(Permission.class, groups);
            plugin.getServer().getServicesManager().unregister(Chat.class, names);
            groups = null;
            names = null;
        }
    }

    /** UUID d'un joueur en ligne désigné par son nom (anciennes méthodes de Vault), ou {@code null}. */
    private static String uuid(String name) {
        Player p = name == null ? null : Bukkit.getPlayerExact(name);
        return p == null ? null : p.getUniqueId().toString();
    }

    private static String uuid(OfflinePlayer player) {
        return player == null ? null : player.getUniqueId().toString();
    }

    static final class Groups extends Permission {
        private final PermissionResolver resolver;

        Groups(Plugin plugin, PermissionResolver resolver) {
            this.plugin = plugin;
            this.resolver = resolver;
        }

        private boolean has(String uuid, String permission) {
            PermissionResolver.Decision d = uuid == null ? null : resolver.check(uuid, permission);
            return d != null && d.value;
        }

        private String[] groups(String uuid) {
            List<String> out = new ArrayList<String>();
            for (PermissionGroup g : uuid == null ? new ArrayList<PermissionGroup>() : resolver.groupsOf(uuid)) {
                out.add(g.name);
            }
            return out.toArray(new String[0]);
        }

        private boolean in(String uuid, String group) {
            for (String g : groups(uuid)) {
                if (g.equalsIgnoreCase(group)) {
                    return true;
                }
            }
            return false;
        }

        private String primary(String uuid) {
            String[] all = groups(uuid);
            return all.length == 0 ? null : all[0];
        }

        @Override
        public String getName() {
            return "Ksmc";
        }

        @Override
        public boolean isEnabled() {
            return plugin == null || plugin.isEnabled();
        }

        @Override
        public boolean hasSuperPermsCompat() {
            return true;
        }

        @Override
        public boolean hasGroupSupport() {
            return true;
        }

        @Override
        public boolean playerHas(String world, String player, String permission) {
            Player p = player == null ? null : Bukkit.getPlayerExact(player);
            return p != null && p.hasPermission(permission);
        }

        @Override
        public boolean playerHas(String world, OfflinePlayer player, String permission) {
            return player != null && (player.getPlayer() != null ? player.getPlayer().hasPermission(permission)
                    : has(uuid(player), permission));
        }

        @Override
        public boolean groupHas(String world, String group, String permission) {
            PermissionResolver.Decision d = resolver.checkGroup(group, permission);
            return d != null && d.value;
        }

        @Override
        public boolean playerInGroup(String world, String player, String group) {
            return in(uuid(player), group);
        }

        @Override
        public boolean playerInGroup(String world, OfflinePlayer player, String group) {
            return in(uuid(player), group);
        }

        @Override
        public String[] getPlayerGroups(String world, String player) {
            return groups(uuid(player));
        }

        @Override
        public String[] getPlayerGroups(String world, OfflinePlayer player) {
            return groups(uuid(player));
        }

        @Override
        public String getPrimaryGroup(String world, String player) {
            return primary(uuid(player));
        }

        @Override
        public String getPrimaryGroup(String world, OfflinePlayer player) {
            return primary(uuid(player));
        }

        @Override
        public String[] getGroups() {
            return resolver.groupNames().toArray(new String[0]);
        }

        // Lecture seule : faux signifie « non fait » pour Vault.

        @Override
        public boolean playerAdd(String world, String player, String permission) {
            return false;
        }

        @Override
        public boolean playerAdd(String world, OfflinePlayer player, String permission) {
            return false;
        }

        @Override
        public boolean playerRemove(String world, String player, String permission) {
            return false;
        }

        @Override
        public boolean playerRemove(String world, OfflinePlayer player, String permission) {
            return false;
        }

        @Override
        public boolean groupAdd(String world, String group, String permission) {
            return false;
        }

        @Override
        public boolean groupRemove(String world, String group, String permission) {
            return false;
        }

        @Override
        public boolean playerAddGroup(String world, String player, String group) {
            return false;
        }

        @Override
        public boolean playerAddGroup(String world, OfflinePlayer player, String group) {
            return false;
        }

        @Override
        public boolean playerRemoveGroup(String world, String player, String group) {
            return false;
        }

        @Override
        public boolean playerRemoveGroup(String world, OfflinePlayer player, String group) {
            return false;
        }
    }

    /** Préfixes et suffixes ; les autres informations de Vault n'existent pas dans Ksmc : valeur par défaut. */
    static final class Names extends Chat {
        private final PermissionResolver resolver;

        Names(Permission groups, PermissionResolver resolver) {
            super(groups);
            this.resolver = resolver;
        }

        @Override
        public String getName() {
            return "Ksmc";
        }

        @Override
        public boolean isEnabled() {
            return true;
        }

        @Override
        public String getPlayerPrefix(String world, String player) {
            String uuid = uuid(player);
            return uuid == null ? "" : resolver.prefix(uuid);
        }

        @Override
        public String getPlayerPrefix(String world, OfflinePlayer player) {
            return resolver.prefix(uuid(player));
        }

        @Override
        public String getPlayerSuffix(String world, String player) {
            String uuid = uuid(player);
            return uuid == null ? "" : resolver.suffix(uuid);
        }

        @Override
        public String getPlayerSuffix(String world, OfflinePlayer player) {
            return resolver.suffix(uuid(player));
        }

        @Override
        public String getGroupPrefix(String world, String group) {
            PermissionGroup g = resolver.group(group);
            return g == null || g.prefix == null ? "" : g.prefix;
        }

        @Override
        public String getGroupSuffix(String world, String group) {
            PermissionGroup g = resolver.group(group);
            return g == null || g.suffix == null ? "" : g.suffix;
        }

        @Override
        public void setPlayerPrefix(String world, String name, String value) {
            // lecture seule
        }

        @Override
        public void setPlayerSuffix(String world, String name, String value) {
            // lecture seule
        }

        @Override
        public int getPlayerInfoInteger(String world, String name, String node, int defaultValue) {
            return defaultValue;
        }

        @Override
        public void setPlayerInfoInteger(String world, String name, String node, int value) {
            // lecture seule
        }

        @Override
        public double getPlayerInfoDouble(String world, String name, String node, double defaultValue) {
            return defaultValue;
        }

        @Override
        public void setPlayerInfoDouble(String world, String name, String node, double value) {
            // lecture seule
        }

        @Override
        public boolean getPlayerInfoBoolean(String world, String name, String node, boolean defaultValue) {
            return defaultValue;
        }

        @Override
        public void setPlayerInfoBoolean(String world, String name, String node, boolean value) {
            // lecture seule
        }

        @Override
        public String getPlayerInfoString(String world, String name, String node, String defaultValue) {
            return defaultValue;
        }

        @Override
        public void setPlayerInfoString(String world, String name, String node, String value) {
            // lecture seule
        }

        @Override
        public void setGroupPrefix(String world, String name, String value) {
            // lecture seule
        }

        @Override
        public void setGroupSuffix(String world, String name, String value) {
            // lecture seule
        }

        @Override
        public int getGroupInfoInteger(String world, String name, String node, int defaultValue) {
            return defaultValue;
        }

        @Override
        public void setGroupInfoInteger(String world, String name, String node, int value) {
            // lecture seule
        }

        @Override
        public double getGroupInfoDouble(String world, String name, String node, double defaultValue) {
            return defaultValue;
        }

        @Override
        public void setGroupInfoDouble(String world, String name, String node, double value) {
            // lecture seule
        }

        @Override
        public boolean getGroupInfoBoolean(String world, String name, String node, boolean defaultValue) {
            return defaultValue;
        }

        @Override
        public void setGroupInfoBoolean(String world, String name, String node, boolean value) {
            // lecture seule
        }

        @Override
        public String getGroupInfoString(String world, String name, String node, String defaultValue) {
            return defaultValue;
        }

        @Override
        public void setGroupInfoString(String world, String name, String node, String value) {
            // lecture seule
        }
    }
}
