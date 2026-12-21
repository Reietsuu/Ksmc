package io.ksmc.bridge.bungee;

import io.ksmc.bridge.BridgeEnv;
import io.ksmc.bridge.KsmcBridge;
import io.ksmc.bridge.Platform;
import io.ksmc.bridge.Router;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executor;
import net.md_5.bungee.api.ChatColor;
import net.md_5.bungee.api.ProxyServer;
import net.md_5.bungee.api.chat.BaseComponent;
import net.md_5.bungee.api.chat.TextComponent;
import net.md_5.bungee.api.config.ServerInfo;
import net.md_5.bungee.api.CommandSender;
import net.md_5.bungee.api.connection.ProxiedPlayer;
import net.md_5.bungee.api.event.LoginEvent;
import net.md_5.bungee.api.event.PermissionCheckEvent;
import net.md_5.bungee.api.event.PlayerDisconnectEvent;
import net.md_5.bungee.api.event.PostLoginEvent;
import net.md_5.bungee.api.event.ProxyPingEvent;
import net.md_5.bungee.api.event.ServerConnectEvent;
import net.md_5.bungee.api.event.ServerKickEvent;
import net.md_5.bungee.api.event.ServerSwitchEvent;
import net.md_5.bungee.api.plugin.Command;
import net.md_5.bungee.api.plugin.Listener;
import net.md_5.bungee.api.plugin.Plugin;
import net.md_5.bungee.event.EventHandler;

/** Bridge Ksmc pour BungeeCord et Waterfall. */
public final class KsmcBungeeBridge extends Plugin implements Listener, Platform {
    private KsmcBridge bridge;

    @Override
    public void onEnable() {
        bridge = new KsmcBridge(BridgeEnv.fromSystem(), this);
        getProxy().getPluginManager().registerListener(this, this);
        bridge.start();
        registerHub();
    }

    @Override
    public void onDisable() {
        if (bridge != null) {
            bridge.close();
        }
    }

    /** Retour au lobby ({@code /hub}, {@code /lobby}, {@code /l}) ; un nom déjà pris par un autre plugin lui est laissé. */
    private void registerHub() {
        for (String name : bridge.hubCommands()) {
            if (getProxy().getPluginManager().isExecutableCommand(name, getProxy().getConsole())) {
                getLogger().warning("[ksmc] /" + name + " appartient déjà à un autre plugin");
                continue;
            }
            getProxy().getPluginManager().registerCommand(this, new Command(name) {
                @Override
                public void execute(CommandSender sender, String[] args) {
                    ProxiedPlayer p = sender instanceof ProxiedPlayer ? (ProxiedPlayer) sender : null;
                    String message = p == null ? bridge.hub(null, null) : bridge.hub(perms(p), p.getUniqueId().toString());
                    if (message != null) {
                        sender.sendMessage(text(message));
                    }
                }
            });
        }
    }

    private static Router.Permissions perms(final ProxiedPlayer p) {
        return new Router.Permissions() {
            public boolean has(String permission) {
                return p.hasPermission(permission);
            }
        };
    }

    // ---- Événements ------------------------------------------------------------------------------

    @EventHandler
    public void onPermissionCheck(PermissionCheckEvent event) {
        if (event.getSender() instanceof ProxiedPlayer) {
            Boolean b = bridge.permissions().check(((ProxiedPlayer) event.getSender()).getUniqueId().toString(),
                    event.getPermission());
            if (b != null) {
                event.setHasPermission(b);
            }
        }
    }

    @EventHandler
    @SuppressWarnings("deprecation")
    public void onLogin(LoginEvent event) {
        UUID uuid = event.getConnection().getUniqueId();
        String banned = uuid == null ? null : bridge.sanctions().banMessage(uuid.toString());
        if (banned != null) {
            event.setCancelled(true);
            event.setCancelReason(text(banned));
        }
    }

    private final Map<String, Command> moduleCommands = new HashMap<String, Command>();

    @Override
    public synchronized void moduleCommands(List<String> names, boolean enabled) {
        for (String name : names) {
            Command known = enabled ? null : moduleCommands.remove(name);
            if (known != null) {
                getProxy().getPluginManager().unregisterCommand(known);
            } else if (enabled && !moduleCommands.containsKey(name)) {
                Command c = moduleCommand(name);
                moduleCommands.put(name, c);
                getProxy().getPluginManager().registerCommand(this, c);
            }
        }
    }

    private Command moduleCommand(final String name) {
        return new Command(name, KsmcBridge.commandPermission(name)) {
            @Override
            public void execute(final CommandSender sender, final String[] args) {
                // hors du thread réseau : la demande peut attendre la réponse du controller
                getProxy().getScheduler().runAsync(KsmcBungeeBridge.this, new Runnable() {
                    public void run() {
                        Router.Permissions perms = new Router.Permissions() {
                            public boolean has(String permission) {
                                return sender.hasPermission(permission);
                            }
                        };
                        boolean player = sender instanceof ProxiedPlayer;
                        for (String line : bridge.moduleCommand(perms,
                                player ? ((ProxiedPlayer) sender).getUniqueId().toString() : null,
                                player ? sender.getName() : "console", name, args)) {
                            sender.sendMessage(text(line));
                        }
                    }
                });
            }
        };
    }

    @EventHandler
    public void onPostLogin(PostLoginEvent event) {
        ProxiedPlayer p = event.getPlayer();
        if (!bridge.allowedToJoin(p.getName(), perms(p))) {
            p.disconnect(text(bridge.maintenanceMessage()));
            return;
        }
        bridge.playerLogin(p.getUniqueId().toString(), p.getName(), p.getPendingConnection().getVersion());
    }

    @EventHandler
    public void onConnect(ServerConnectEvent event) {
        ProxiedPlayer p = event.getPlayer();
        if (event.getReason() != ServerConnectEvent.Reason.JOIN_PROXY) {
            // Service plein : le joueur reste où il est et entre dans la file d'attente.
            if (!event.isCancelled() && bridge.queue().hold(p.getUniqueId().toString(), p.getName(),
                    p.getServer() == null ? null : p.getServer().getInfo().getName(), event.getTarget().getName(), perms(p))) {
                event.setCancelled(true);
            }
            return;
        }
        InetSocketAddress host = p.getPendingConnection().getVirtualHost();
        String target = bridge.initialServer(p.getUniqueId().toString(), p.getName(), perms(p),
                host == null ? null : host.getHostString());
        ServerInfo server = target == null ? null : getProxy().getServerInfo(target);
        if (server != null) {
            event.setTarget(server);
        } else {
            event.setCancelled(true);
            p.disconnect(text(bridge.noFallbackMessage()));
        }
    }

    @EventHandler
    public void onKick(ServerKickEvent event) {
        String target = bridge.fallbackAfterKick(perms(event.getPlayer()), event.getKickedFrom().getName());
        ServerInfo server = target == null ? null : getProxy().getServerInfo(target);
        if (server != null) {
            event.setCancelServer(server);
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onSwitch(ServerSwitchEvent event) {
        ProxiedPlayer p = event.getPlayer();
        bridge.playerSwitch(p.getUniqueId().toString(), p.getName(), p.getServer().getInfo().getName());
    }

    @EventHandler
    public void onDisconnect(PlayerDisconnectEvent event) {
        bridge.playerDisconnect(event.getPlayer().getUniqueId().toString());
    }

    @EventHandler
    public void onPing(ProxyPingEvent event) {
        if (event.getResponse() != null && event.getResponse().getPlayers() != null) {
            event.getResponse().getPlayers().setOnline(bridge.networkPlayers());
            event.getResponse().getPlayers().setMax(bridge.networkMaxPlayers());
        }
    }

    // ---- Platform --------------------------------------------------------------------------------

    @Override
    public String name() {
        return "bungeecord";
    }

    @Override
    public void log(String message) {
        getLogger().info(message);
    }

    @Override
    @SuppressWarnings("deprecation")
    public void registerServer(String name, String host, int port) {
        ServerInfo info = getProxy().constructServerInfo(name, InetSocketAddress.createUnresolved(host, port), name, false);
        getProxy().getServers().put(name, info);
        getLogger().info("[ksmc] serveur ajouté : " + name + " (" + host + ":" + port + ")");
    }

    @Override
    @SuppressWarnings("deprecation")
    public void unregisterServer(String name) {
        if (getProxy().getServers().remove(name) != null) {
            getLogger().info("[ksmc] serveur retiré : " + name);
        }
    }

    @Override
    public List<OnlinePlayer> onlinePlayers() {
        List<OnlinePlayer> out = new ArrayList<OnlinePlayer>();
        for (ProxiedPlayer p : getProxy().getPlayers()) {
            out.add(new OnlinePlayer(p.getUniqueId().toString(), p.getName(),
                    p.getServer() == null ? null : p.getServer().getInfo().getName(), p.getPendingConnection().getVersion()));
        }
        return out;
    }

    private ProxiedPlayer player(String idOrName) {
        try {
            return getProxy().getPlayer(UUID.fromString(idOrName));
        } catch (IllegalArgumentException notUuid) {
            return getProxy().getPlayer(idOrName);
        }
    }

    @Override
    public boolean sendPlayer(String player, String server) {
        ProxiedPlayer p = player(player);
        ServerInfo s = getProxy().getServerInfo(server);
        if (p == null || s == null) {
            return false;
        }
        p.connect(s);
        return true;
    }

    @Override
    public boolean kickPlayer(String player, String reason) {
        ProxiedPlayer p = player(player);
        if (p == null) {
            return false;
        }
        p.disconnect(text(reason));
        return true;
    }

    @Override
    public boolean messagePlayer(String player, String message) {
        ProxiedPlayer p = player(player);
        if (p == null) {
            return false;
        }
        p.sendMessage(text(message));
        return true;
    }

    @Override
    public boolean titlePlayer(String player, String title, String subtitle) {
        ProxiedPlayer p = player(player);
        if (p == null) {
            return false;
        }
        ProxyServer.getInstance().createTitle().title(text(title)).subTitle(text(subtitle))
                .fadeIn(10).stay(60).fadeOut(10).send(p);
        return true;
    }

    @Override
    @SuppressWarnings("deprecation")
    public int maxPlayers() {
        return getProxy().getConfig().getPlayerLimit() > 0 ? getProxy().getConfig().getPlayerLimit()
                : getProxy().getConfig().getListeners().iterator().next().getMaxPlayers();
    }

    @Override
    public String motd() {
        return getProxy().getConfig().getListeners().iterator().next().getMotd();
    }

    @Override
    public Double tps() {
        return null;
    }

    @Override
    public void tablistText(String player, String header, String footer) {
        ProxiedPlayer p = player(player);
        if (p != null && header == null) {
            p.resetTabHeader();
        } else if (p != null) {
            p.setTabHeader(text(header), text(footer));
        }
    }

    @Override
    public boolean hasPermission(String player, String permission) {
        ProxiedPlayer p = player(player);
        return p != null && p.hasPermission(permission);
    }

    @Override
    public int ping(String player) {
        ProxiedPlayer p = player(player);
        return p == null ? -1 : p.getPing();
    }

    @SuppressWarnings("deprecation")
    private static BaseComponent[] text(String legacy) {
        return TextComponent.fromLegacyText(ChatColor.translateAlternateColorCodes('&', legacy == null ? "" : legacy));
    }

    /** BungeeCord n'a pas de thread principal : les rappels des plugins passent par son ordonnanceur. */
    @Override
    public Executor mainThread() {
        return task -> getProxy().getScheduler().runAsync(this, task);
    }
}
