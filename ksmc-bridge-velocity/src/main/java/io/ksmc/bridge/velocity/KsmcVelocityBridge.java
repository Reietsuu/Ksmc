package io.ksmc.bridge.velocity;

import com.google.inject.Inject;
import com.velocitypowered.api.command.CommandManager;
import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.event.ResultedEvent;
import com.velocitypowered.api.event.PostOrder;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.connection.LoginEvent;
import com.velocitypowered.api.event.connection.PostLoginEvent;
import com.velocitypowered.api.event.permission.PermissionsSetupEvent;
import com.velocitypowered.api.event.player.KickedFromServerEvent;
import com.velocitypowered.api.event.player.PlayerChooseInitialServerEvent;
import com.velocitypowered.api.event.player.ServerConnectedEvent;
import com.velocitypowered.api.event.player.ServerPreConnectEvent;
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent;
import com.velocitypowered.api.event.proxy.ProxyPingEvent;
import com.velocitypowered.api.event.proxy.ProxyPreShutdownEvent;
import com.velocitypowered.api.event.proxy.ProxyShutdownEvent;
import com.velocitypowered.api.permission.PermissionFunction;
import com.velocitypowered.api.permission.Tristate;
import com.velocitypowered.api.plugin.Plugin;
import com.velocitypowered.api.proxy.ConsoleCommandSource;
import com.velocitypowered.api.network.ProtocolVersion;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.player.TabListEntry;
import com.velocitypowered.api.util.GameProfile;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import com.velocitypowered.api.proxy.server.ServerInfo;
import com.velocitypowered.api.proxy.server.ServerPing;
import io.ksmc.bridge.BridgeEnv;
import io.ksmc.bridge.FreezeResponse;
import io.ksmc.bridge.KsmcBridge;
import io.ksmc.bridge.NetworkCommands;
import io.ksmc.bridge.NetworkTablist;
import io.ksmc.bridge.Platform;
import io.ksmc.bridge.Router;
import io.ksmc.bridge.TransferPlan;
import io.ksmc.bridge.Watchdog;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.title.Title;
import org.slf4j.Logger;

/** Bridge Ksmc pour Velocity : enregistrement dynamique des serveurs, routage, joueurs. */
@Plugin(id = "ksmc-bridge", name = "Ksmc Bridge", version = io.ksmc.bridge.BridgeVersion.VERSION,
        description = "Intégration de Velocity au cloud Ksmc", authors = {"Ksmc"})
public final class KsmcVelocityBridge implements Platform {
    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacyAmpersand();

    private final ProxyServer proxy;
    private final Logger logger;
    private KsmcBridge bridge;
    private Watchdog watchdog;
    /** Commande console {@code ksmc freeze-test}, active seulement avec {@code ksmc.watchdog.test: true}. */
    private static final String FREEZE_TEST = "freeze-test";
    private volatile boolean freezeTest;
    private ScheduledExecutorService heartbeats;

    @Inject
    public KsmcVelocityBridge(ProxyServer proxy, Logger logger) {
        this.proxy = proxy;
        this.logger = logger;
    }

    @Subscribe
    public void onInitialize(ProxyInitializeEvent event) {
        bridge = new KsmcBridge(BridgeEnv.fromSystem(), this);
        bridge.start();
        registerCommands();
        registerHub();
        startWatchdog();
    }

    /** Battements du planificateur (1 s) et du bus d'événements (5 s), surveillés par un thread du bridge. */
    private void startWatchdog() {
        Watchdog dog = bridge.watchdog();
        if (dog == null) {
            return;
        }
        watchdog = dog;
        proxy.getScheduler().buildTask(this, dog::beatScheduler).repeat(1, TimeUnit.SECONDS).schedule();
        heartbeats = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "ksmc-heartbeat");
            t.setDaemon(true);
            return t;
        });
        heartbeats.scheduleAtFixedRate(() -> proxy.getEventManager().fire(new KsmcHeartbeatEvent())
                .thenRun(dog::beatEvents), 0, 5, TimeUnit.SECONDS);
        dog.start(reason -> new FreezeResponse(bridge, new FreezeResponse.Actions() {
            public List<TransferPlan.Candidate> candidates() {
                return drainCandidates();
            }

            public void execute(TransferPlan.Step step) {
                KsmcVelocityBridge.this.execute(step);
            }

            public void sleep(long millis) throws InterruptedException {
                Thread.sleep(millis);
            }

            public void halt(int code) {
                Runtime.getRuntime().halt(code);
            }
        }).run(reason));
    }

    /** Arrêt normal : plus de surveillance (un drainage long n'est pas un gel). */
    private void stopWatchdog() {
        if (watchdog != null) {
            watchdog.stop();
            heartbeats.shutdownNow();
        }
    }

    @Subscribe
    public void onHeartbeat(KsmcHeartbeatEvent event) throws InterruptedException {
        // Traversée du bus : rien à faire, sauf en test du chien de garde (simule un plugin qui bloque).
        while (freezeTest) {
            Thread.sleep(1000);
        }
    }

    /** Commandes réseau : {@code /ksmc <commande>} et, sauf {@code ksmc.commands.replace-builtin: false}, en direct. */
    private final Set<String> moduleCommands = new HashSet<>();

    private void registerCommands() {
        CommandManager commands = proxy.getCommandManager();
        commands.register(commands.metaBuilder("ksmc").build(), (SimpleCommand) inv -> {
            String[] args = inv.arguments();
            String name = args.length == 0 ? "" : args[0];
            if (FREEZE_TEST.equals(name) && inv.source() instanceof ConsoleCommandSource
                    && "true".equals(bridge.env().property("ksmc.watchdog.test", "false"))) {
                freezeTest = true;
                logger.warn("[ksmc] test du chien de garde : le bus d'événements est bloqué");
                return;
            }
            run(inv.source(), name, Arrays.copyOfRange(args, Math.min(1, args.length), args.length));
        });
        if ("false".equals(bridge.env().property("ksmc.commands.replace-builtin", "true"))) {
            return;
        }
        for (String name : NetworkCommands.NAMES) {
            commands.unregister(name);
            commands.register(commands.metaBuilder(name).build(), (SimpleCommand) inv -> run(inv.source(), name, inv.arguments()));
        }
    }

    /** Retour au lobby ({@code /hub}, {@code /lobby}, {@code /l}) ; un nom déjà pris par un autre plugin lui est laissé. */
    private void registerHub() {
        CommandManager commands = proxy.getCommandManager();
        for (String name : bridge.hubCommands()) {
            if (commands.hasCommand(name)) {
                logger.warn("[ksmc] /{} appartient déjà à un autre plugin", name);
                continue;
            }
            commands.register(commands.metaBuilder(name).plugin(this).build(), (SimpleCommand) inv -> {
                String message = bridge.hub(inv.source()::hasPermission,
                        inv.source() instanceof Player p ? p.getUniqueId().toString() : null);
                if (message != null) {
                    inv.source().sendMessage(text(message));
                }
            });
        }
    }

    @Override
    public synchronized void moduleCommands(List<String> names, boolean enabled) {
        CommandManager commands = proxy.getCommandManager();
        for (String name : names) {
            if (!enabled) {
                if (moduleCommands.remove(name)) {
                    commands.unregister(name);
                }
            } else if (moduleCommands.add(name)) {
                commands.register(commands.metaBuilder(name).plugin(this).build(), new SimpleCommand() {
                    @Override
                    public void execute(Invocation inv) {
                        run(inv.source(), name, inv.arguments());
                    }

                    /** Sans la permission, Velocity laisse la commande au serveur (ex. /ban de Minecraft pour un opérateur). */
                    @Override
                    public boolean hasPermission(Invocation inv) {
                        String permission = KsmcBridge.commandPermission(name);
                        return permission == null || inv.source() instanceof ConsoleCommandSource
                                || inv.source().hasPermission(permission);
                    }
                });
            }
        }
    }

    /** Service plein : le joueur reste où il est et entre dans la file d'attente. */
    @Subscribe(order = PostOrder.LAST)
    public void onServerPreConnect(ServerPreConnectEvent event) {
        Player p = event.getPlayer();
        String target = event.getResult().getServer().map(s -> s.getServerInfo().getName()).orElse(null);
        String current = p.getCurrentServer().map(s -> s.getServerInfo().getName()).orElse(null);
        if (target != null && bridge.queue().hold(p.getUniqueId().toString(), p.getUsername(), current, target, p::hasPermission)) {
            event.setResult(ServerPreConnectEvent.ServerResult.denied());
        }
    }

    private void run(CommandSource source, String name, String[] args) {
        Router.Permissions perms = p -> source instanceof ConsoleCommandSource || source.hasPermission(p);
        String issuer = source instanceof Player p ? p.getUsername() : "console";
        String uuid = source instanceof Player p ? p.getUniqueId().toString() : null;
        for (String line : KsmcBridge.isModuleCommand(name)
                ? bridge.moduleCommand(perms, uuid, issuer, name, args)
                : bridge.commands().execute(perms, name, args)) {
            source.sendMessage(text(line));
        }
    }

    /** Permissions du réseau d'abord, puis celles prévues par Velocity ou un autre plugin. */
    @Subscribe(order = PostOrder.LAST)
    public void onPermissionsSetup(PermissionsSetupEvent event) {
        if (bridge == null || !(event.getSubject() instanceof Player p)) {
            return;
        }
        PermissionFunction fallback = event.createFunction(event.getSubject());
        String uuid = p.getUniqueId().toString();
        event.setProvider(subject -> permission -> {
            Boolean b = bridge.permissions().check(uuid, permission);
            return b == null ? fallback.getPermissionValue(permission) : Tristate.fromBoolean(b);
        });
    }

    /** Avant que Velocity ne déconnecte les joueurs : transfert vers un autre proxy de la task, sinon expulsion. */
    @Subscribe
    public void onPreShutdown(ProxyPreShutdownEvent event) {
        stopWatchdog();
        if (bridge == null || !bridge.env().isManaged()) {
            return;
        }
        List<TransferPlan.Candidate> candidates = drainCandidates();
        if (candidates.isEmpty()) {
            return;
        }
        int transferred = 0;
        for (TransferPlan.Step step : bridge.drain(candidates)) {
            execute(step);
            transferred += step.isTransfer() ? 1 : 0;
        }
        logger.info("[ksmc] arrêt : {} joueur(s) transféré(s), {} déconnecté(s)", transferred, candidates.size() - transferred);
    }

    private List<TransferPlan.Candidate> drainCandidates() {
        List<TransferPlan.Candidate> candidates = new ArrayList<>();
        for (Player p : proxy.getAllPlayers()) {
            InetSocketAddress host = p.getVirtualHost().orElse(null);
            candidates.add(new TransferPlan.Candidate(p.getUniqueId().toString(), p.getProtocolVersion().getProtocol(),
                    host == null ? null : host.getHostString(), host == null ? 0 : host.getPort()));
        }
        return candidates;
    }

    private void execute(TransferPlan.Step step) {
        Optional<Player> p = proxy.getPlayer(UUID.fromString(step.uuid));
        if (p.isEmpty()) {
            return;
        }
        if (step.isTransfer()) {
            p.get().transferToHost(InetSocketAddress.createUnresolved(step.host, step.port));
        } else {
            p.get().disconnect(text(step.message));
        }
    }

    @Subscribe
    public void onShutdown(ProxyShutdownEvent event) {
        stopWatchdog();
        if (bridge != null) {
            bridge.close();
        }
    }

    // ---- Événements ------------------------------------------------------------------------------

    @Subscribe
    public void onLogin(LoginEvent event) {
        Player p = event.getPlayer();
        String banned = bridge.sanctions().banMessage(p.getUniqueId().toString());
        if (banned != null) {
            event.setResult(ResultedEvent.ComponentResult.denied(text(banned)));
            return;
        }
        if (!bridge.allowedToJoin(p.getUsername(), p::hasPermission)) {
            event.setResult(ResultedEvent.ComponentResult.denied(text(bridge.maintenanceMessage())));
            return;
        }
        String denied = bridge.admitPlayer(p.getUniqueId().toString(), p.getUsername(), p.getProtocolVersion().getProtocol());
        if (denied != null) {
            event.setResult(ResultedEvent.ComponentResult.denied(text(denied)));
        }
    }

    @Subscribe
    public void onPostLogin(PostLoginEvent event) {
        Player p = event.getPlayer();
        bridge.playerLogin(p.getUniqueId().toString(), p.getUsername(), p.getProtocolVersion().getProtocol());
    }

    @Subscribe
    public void onChooseInitialServer(PlayerChooseInitialServerEvent event) {
        Player p = event.getPlayer();
        String host = p.getVirtualHost().map(InetSocketAddress::getHostString).orElse(null);
        String target = bridge.initialServer(p.getUniqueId().toString(), p.getUsername(), p::hasPermission, host);
        Optional<RegisteredServer> server = target == null ? Optional.empty() : proxy.getServer(target);
        if (server.isPresent()) {
            event.setInitialServer(server.get());
        } else {
            event.setInitialServer(null);
            p.disconnect(text(bridge.noFallbackMessage()));
        }
    }

    @Subscribe
    public void onKicked(KickedFromServerEvent event) {
        String from = event.getServer().getServerInfo().getName();
        String target = bridge.fallbackAfterKick(event.getPlayer()::hasPermission, from);
        Optional<RegisteredServer> server = target == null ? Optional.empty() : proxy.getServer(target);
        if (server.isPresent()) {
            event.setResult(KickedFromServerEvent.RedirectPlayer.create(server.get()));
        } else if (!event.kickedDuringServerConnect()) {
            event.setResult(KickedFromServerEvent.DisconnectPlayer.create(
                    event.getServerKickReason().orElse(text(bridge.noFallbackMessage()))));
        }
    }

    @Subscribe
    public void onServerConnected(ServerConnectedEvent event) {
        Player p = event.getPlayer();
        bridge.playerSwitch(p.getUniqueId().toString(), p.getUsername(), event.getServer().getServerInfo().getName());
    }

    @Subscribe
    public void onDisconnect(DisconnectEvent event) {
        bridge.playerDisconnect(event.getPlayer().getUniqueId().toString());
    }

    @Subscribe
    public void onPing(ProxyPingEvent event) {
        ServerPing ping = event.getPing();
        event.setPing(ping.asBuilder()
                .onlinePlayers(bridge.networkPlayers())
                .maximumPlayers(bridge.networkMaxPlayers())
                .build());
    }

    // ---- Platform --------------------------------------------------------------------------------

    @Override
    public String name() {
        return "velocity";
    }

    @Override
    public void log(String message) {
        logger.info(message);
    }

    @Override
    public void registerServer(String name, String host, int port) {
        proxy.getServer(name).ifPresent(s -> proxy.unregisterServer(s.getServerInfo()));
        proxy.registerServer(new ServerInfo(name, InetSocketAddress.createUnresolved(host, port)));
        logger.info("[ksmc] serveur ajouté : {} ({}:{})", name, host, port);
    }

    @Override
    public void unregisterServer(String name) {
        proxy.getServer(name).ifPresent(s -> {
            proxy.unregisterServer(s.getServerInfo());
            logger.info("[ksmc] serveur retiré : {}", name);
        });
    }

    @Override
    public List<OnlinePlayer> onlinePlayers() {
        List<OnlinePlayer> out = new ArrayList<>();
        for (Player p : proxy.getAllPlayers()) {
            out.add(new OnlinePlayer(p.getUniqueId().toString(), p.getUsername(),
                    p.getCurrentServer().map(s -> s.getServerInfo().getName()).orElse(null),
                    p.getProtocolVersion().getProtocol()));
        }
        return out;
    }

    private Optional<Player> player(String idOrName) {
        try {
            return proxy.getPlayer(UUID.fromString(idOrName));
        } catch (IllegalArgumentException notUuid) {
            return proxy.getPlayer(idOrName);
        }
    }

    @Override
    public boolean sendPlayer(String player, String server) {
        Optional<Player> p = player(player);
        Optional<RegisteredServer> s = proxy.getServer(server);
        if (p.isEmpty() || s.isEmpty()) {
            return false;
        }
        p.get().createConnectionRequest(s.get()).fireAndForget();
        return true;
    }

    @Override
    public boolean kickPlayer(String player, String reason) {
        return player(player).map(p -> {
            p.disconnect(text(reason));
            return true;
        }).orElse(false);
    }

    @Override
    public boolean messagePlayer(String player, String message) {
        return player(player).map(p -> {
            p.sendMessage(text(message));
            return true;
        }).orElse(false);
    }

    @Override
    public boolean titlePlayer(String player, String title, String subtitle) {
        return player(player).map(p -> {
            p.showTitle(Title.title(text(title), text(subtitle),
                    Title.Times.times(Duration.ofMillis(500), Duration.ofSeconds(3), Duration.ofMillis(500))));
            return true;
        }).orElse(false);
    }

    @Override
    public int maxPlayers() {
        return proxy.getConfiguration().getShowMaxPlayers();
    }

    @Override
    public String motd() {
        return LEGACY.serialize(proxy.getConfiguration().getMotd());
    }

    @Override
    public Double tps() {
        return null;
    }

    @Override
    public void tablistText(String player, String header, String footer) {
        player(player).filter(KsmcVelocityBridge::hasTabText).ifPresent(p -> {
            if (header == null) {
                p.clearPlayerListHeaderAndFooter();
            } else {
                p.sendPlayerListHeaderAndFooter(text(header), text(footer));
            }
        });
    }

    @Override
    public void tablistNames(String viewer, Map<String, NetworkTablist.Entry> names, boolean sorted) {
        player(viewer).filter(KsmcVelocityBridge::hasTabText).ifPresent(p -> {
            boolean ordered = p.getProtocolVersion().noLessThan(ProtocolVersion.MINECRAFT_1_21_2);
            for (TabListEntry e : p.getTabList().getEntries()) {
                if (isOther(e.getProfile().getId())) {
                    continue;
                }
                NetworkTablist.Entry wanted = names == null ? null : names.get(e.getProfile().getId().toString());
                if (names != null && wanted == null) {
                    continue;
                }
                Component name = wanted == null ? null : text(wanted.name.replace("{player}", e.getProfile().getName()));
                if (!java.util.Objects.equals(name, e.getDisplayNameComponent().orElse(null))) {
                    e.setDisplayName(name);
                }
                int order = wanted == null || !sorted ? 0 : wanted.order;
                if (ordered && e.getListOrder() != order) {
                    e.setListOrder(order);
                }
            }
        });
    }

    /**
     * UUID d'une ligne ajoutée : celui du joueur, en version 12 (inutilisée). Avec le vrai UUID, la ligne se confondrait avec celle du
     * serveur quand les deux joueurs s'y rejoignent, et la retirer rendrait le joueur invisible.
     */
    static UUID otherId(String player) {
        UUID u = UUID.fromString(player);
        return new UUID(u.getMostSignificantBits() & ~0xF000L | 0xC000L, u.getLeastSignificantBits());
    }

    static boolean isOther(UUID line) {
        return line.version() == 12;
    }

    @Override
    public void tablistOthers(String viewer, List<NetworkTablist.Other> others, boolean sorted) {
        player(viewer).filter(KsmcVelocityBridge::hasTabText).ifPresent(p -> {
            Map<UUID, TabListEntry> shown = new HashMap<>();
            int free = NetworkTablist.MAX_LINES;
            for (TabListEntry e : p.getTabList().getEntries()) {
                if (isOther(e.getProfile().getId())) {
                    shown.put(e.getProfile().getId(), e);
                } else {
                    free--;
                }
            }
            boolean ordered = sorted && p.getProtocolVersion().noLessThan(ProtocolVersion.MINECRAFT_1_21_2);
            List<TabListEntry> added = new ArrayList<>();
            for (NetworkTablist.Other o : others.subList(0, Math.max(0, Math.min(free, others.size())))) {
                UUID id = otherId(o.uuid);
                Component name = text(o.entry.name.replace("{player}", o.player));
                int order = ordered ? o.entry.order : 0;
                TabListEntry e = shown.remove(id);
                if (e == null) {
                    // le skin n'est connu que pour les joueurs de ce proxy
                    List<GameProfile.Property> skin = player(o.uuid).map(x -> x.getGameProfile().getProperties()).orElse(List.of());
                    added.add(TabListEntry.builder().tabList(p.getTabList()).profile(new GameProfile(id, o.player, skin))
                            .displayName(name).listOrder(order).build());
                    continue;
                }
                if (!name.equals(e.getDisplayNameComponent().orElse(null))) {
                    e.setDisplayName(name);
                }
                if (ordered && e.getListOrder() != order) {
                    e.setListOrder(order);
                }
            }
            shown.keySet().forEach(p.getTabList()::removeEntry);
            added.forEach(p.getTabList()::addEntry);
        });
    }

    /** Minecraft 1.7 n'a ni textes autour de la liste, ni noms libres. */
    private static boolean hasTabText(Player p) {
        return p.getProtocolVersion().noLessThan(ProtocolVersion.MINECRAFT_1_8);
    }

    @Override
    public boolean hasPermission(String player, String permission) {
        return player(player).map(p -> p.hasPermission(permission)).orElse(false);
    }

    @Override
    public int ping(String player) {
        return player(player).map(p -> (int) p.getPing()).orElse(-1);
    }

    private static Component text(String legacy) {
        return LEGACY.deserialize(legacy == null ? "" : legacy);
    }

    /** Velocity n'a pas de thread principal : les rappels des plugins passent par son ordonnanceur. */
    @Override
    public Executor mainThread() {
        return task -> proxy.getScheduler().buildTask(this, task).schedule();
    }
}
