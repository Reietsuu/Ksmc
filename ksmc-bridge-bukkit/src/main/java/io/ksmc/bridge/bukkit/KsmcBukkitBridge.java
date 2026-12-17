package io.ksmc.bridge.bukkit;

import io.ksmc.bridge.BridgeEnv;
import io.ksmc.bridge.KsmcBridge;
import io.ksmc.bridge.Platform;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

/** Bridge Ksmc pour Spigot/Paper (1.8.8 et plus récent). */
public final class KsmcBukkitBridge extends JavaPlugin implements Platform {
    private KsmcBridge bridge;
    private Method paperTps;
    private BukkitPermissions permissions;
    private ScheduledExecutorService signTimer;
    private BukkitNpcs npcs;
    /** {@code null} sur Folia, qui n'a pas de tableaux par joueur. */
    private volatile BukkitSidebar sidebar;
    /** {@link VaultBridge}, typé {@code Runnable} : la classe ne se charge qu'avec Vault. */
    private Runnable vault;

    @Override
    public void onEnable() {
        try {
            paperTps = Bukkit.class.getMethod("getTPS");
        } catch (NoSuchMethodException spigot) {
            paperTps = null;
        }
        bridge = new KsmcBridge(BridgeEnv.fromSystem(), this);
        bridge.start();
        if (bridge.env().isManaged()) {
            permissions = new BukkitPermissions(bridge.permissions(), getLogger());
            permissions.selfCheck(getServer());
            getServer().getPluginManager().registerEvents(permissions, this);
            for (Player p : Bukkit.getOnlinePlayers()) { // /reload
                permissions.install(p);
            }
            startSigns();
            startVault();
            if (!isFolia()) {
                sidebar = new BukkitSidebar();
                getServer().getPluginManager().registerEvents(sidebar, this);
            }
            getServer().getPluginManager().registerEvents(new BukkitMutes(bridge.sanctions()), this);
        }
    }

    private void startVault() {
        if (getServer().getPluginManager().getPlugin("Vault") == null) {
            return;
        }
        try {
            final VaultBridge v = new VaultBridge(this, bridge.permissions().resolver());
            vault = new Runnable() {
                public void run() {
                    v.update();
                }
            };
            vault.run();
        } catch (LinkageError e) {
            getLogger().warning("[ksmc] version de Vault non prise en charge : " + e);
        }
    }

    private void startSigns() {
        BukkitNpcs.ClickGuard clicks = new BukkitNpcs.ClickGuard();
        final BukkitSigns signs = new BukkitSigns(this, bridge.signs(), clicks);
        npcs = new BukkitNpcs(this, bridge.signs(), clicks);
        getServer().getPluginManager().registerEvents(npcs, this);
        getCommand("cloudnpc").setExecutor(npcs);
        getServer().getPluginManager().registerEvents(signs, this);
        getCommand("cloudsign").setExecutor(signs);
        // Pas l'ordonnanceur Bukkit : absent de Folia. Le dessin, lui, passe par le thread du bloc (runAt).
        signTimer = Executors.newSingleThreadScheduledExecutor(new ThreadFactory() {
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "ksmc-signs");
                t.setDaemon(true);
                return t;
            }
        });
        signTimer.scheduleWithFixedDelay(new Runnable() {
            private boolean failed;

            public void run() {
                try {
                    signs.refresh();
                    npcs.refresh();
                    failed = false;
                } catch (RuntimeException e) {
                    if (!failed) { // une fois par panne, pas chaque seconde
                        getLogger().log(java.util.logging.Level.WARNING, "[ksmc] panneaux non rafraîchis", e);
                    }
                    failed = true;
                }
            }
        }, 1, 1, TimeUnit.SECONDS);
    }

    @Override
    public void onDisable() {
        if (signTimer != null) {
            signTimer.shutdownNow();
        }
        if (npcs != null) {
            npcs.clear();
        }
        if (sidebar != null) {
            sidebar.clear();
        }
        if (permissions != null) {
            for (Player p : Bukkit.getOnlinePlayers()) {
                permissions.uninstall(p);
            }
        }
        if (bridge != null) {
            bridge.close();
        }
    }

    /** Exécute sur le thread principal du serveur (API Bukkit non thread-safe) et attend le résultat. */
    private <T> T sync(Callable<T> task, T fallback) {
        if (Bukkit.isPrimaryThread()) {
            try {
                return task.call();
            } catch (Exception e) {
                return fallback;
            }
        }
        try {
            FutureTask<T> result = new FutureTask<T>(task);
            mainThread().execute(result); // callSyncMethod n'existe pas sur Folia
            return result.get(5, TimeUnit.SECONDS);
        } catch (Exception e) {
            return fallback;
        }
    }

    private static Player player(String idOrName) {
        try {
            return Bukkit.getPlayer(UUID.fromString(idOrName));
        } catch (IllegalArgumentException notUuid) {
            return Bukkit.getPlayerExact(idOrName);
        }
    }

    private static String color(String s) {
        return ChatColor.translateAlternateColorCodes('&', s == null ? "" : s);
    }

    @Override
    public String name() {
        return "bukkit";
    }

    @Override
    public void log(String message) {
        getLogger().info(message);
    }

    @Override
    public void registerServer(String name, String host, int port) {
        // Sans objet sur un serveur de jeu.
    }

    @Override
    public void unregisterServer(String name) {
        // Sans objet sur un serveur de jeu.
    }

    @Override
    public List<OnlinePlayer> onlinePlayers() {
        return sync(new Callable<List<OnlinePlayer>>() {
            public List<OnlinePlayer> call() {
                List<OnlinePlayer> out = new ArrayList<OnlinePlayer>();
                for (Player p : Bukkit.getOnlinePlayers()) {
                    out.add(new OnlinePlayer(p.getUniqueId().toString(), p.getName(), null, 0));
                }
                return out;
            }
        }, new ArrayList<OnlinePlayer>());
    }

    @Override
    public boolean sendPlayer(String player, String server) {
        return false; // L'envoi vers un autre serveur est fait par le proxy.
    }

    @Override
    public boolean kickPlayer(final String player, final String reason) {
        return sync(new Callable<Boolean>() {
            public Boolean call() {
                Player p = player(player);
                if (p == null) {
                    return false;
                }
                final Player target = p;
                runAt(p.getLocation(), new Runnable() {
                    public void run() {
                        target.kickPlayer(color(reason));
                    }
                });
                return true;
            }
        }, false);
    }

    @Override
    public boolean messagePlayer(final String player, final String message) {
        return sync(new Callable<Boolean>() {
            public Boolean call() {
                Player p = player(player);
                if (p == null) {
                    return false;
                }
                p.sendMessage(color(message));
                return true;
            }
        }, false);
    }

    @Override
    @SuppressWarnings("deprecation")
    public boolean titlePlayer(final String player, final String title, final String subtitle) {
        return sync(new Callable<Boolean>() {
            public Boolean call() {
                Player p = player(player);
                if (p == null) {
                    return false;
                }
                p.sendTitle(color(title), color(subtitle));
                return true;
            }
        }, false);
    }

    @Override
    public void sidebar(final String player, final String title, final List<String> lines) {
        final BukkitSidebar s = sidebar;
        if (s == null) {
            return;
        }
        mainThread().execute(new Runnable() {
            public void run() {
                Player p = player(player);
                if (p != null) {
                    List<String> colored = new ArrayList<String>();
                    for (String line : lines) {
                        colored.add(color(line));
                    }
                    s.show(p, title == null ? null : color(title), colored);
                }
            }
        });
    }

    @Override
    public int maxPlayers() {
        return Bukkit.getMaxPlayers();
    }

    @Override
    public String motd() {
        return Bukkit.getMotd();
    }

    @Override
    public Double tps() {
        if (paperTps == null) {
            return null;
        }
        try {
            double[] tps = (double[]) paperTps.invoke(null);
            return Math.min(20.0, Math.round(tps[0] * 100.0) / 100.0);
        } catch (Exception e) {
            return null;
        }
    }

    @Override
    public void permissionsChanged() {
        if (permissions != null) {
            mainThread().execute(new Runnable() {
                public void run() {
                    if (vault != null) {
                        vault.run();
                    }
                    for (final Player p : Bukkit.getOnlinePlayers()) {
                        runAt(p.getLocation(), new Runnable() {
                            public void run() {
                                permissions.refreshCommands(p);
                            }
                        });
                    }
                }
            });
        }
    }

    private volatile Executor mainThread;
    private volatile boolean onFolia;

    /** Thread principal (ordonnanceur Bukkit) ; Folia : ordonnanceur de la région globale. */
    @Override
    public Executor mainThread() {
        Executor e = mainThread;
        if (e == null) {
            e = folia();
            onFolia = e != null;
            if (e == null) {
                e = task -> {
                    if (Bukkit.isPrimaryThread()) {
                        task.run();
                    } else if (isEnabled()) {
                        Bukkit.getScheduler().runTask(this, task);
                    }
                };
            }
            mainThread = e;
        }
        return e;
    }

    boolean isFolia() {
        mainThread();
        return onFolia;
    }

    /** Exécute sur le thread qui gère ce bloc : celui de sa région sur Folia, le thread principal ailleurs. */
    void runAt(final Location at, final Runnable task) {
        mainThread();
        if (!onFolia) {
            mainThread().execute(task);
            return;
        }
        try {
            Object scheduler = org.bukkit.Server.class.getMethod("getRegionScheduler").invoke(getServer());
            Class.forName("io.papermc.paper.threadedregions.scheduler.RegionScheduler")
                    .getMethod("execute", Plugin.class, Location.class, Runnable.class).invoke(scheduler, this, at, task);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Ordonnanceur global de Folia (absent de l'API 1.8.8, donc par réflexion), ou {@code null} hors Folia. */
    private Executor folia() {
        try {
            Class.forName("io.papermc.paper.threadedregions.RegionizedServer");
            final Object scheduler = org.bukkit.Server.class.getMethod("getGlobalRegionScheduler").invoke(getServer());
            final Method execute = Class.forName("io.papermc.paper.threadedregions.scheduler.GlobalRegionScheduler")
                    .getMethod("execute", Plugin.class, Runnable.class);
            return task -> {
                try {
                    execute.invoke(scheduler, this, task);
                } catch (ReflectiveOperationException ex) {
                    getLogger().warning("[ksmc] tâche non planifiée : " + ex);
                }
            };
        } catch (ReflectiveOperationException notFolia) {
            return null;
        }
    }
}
