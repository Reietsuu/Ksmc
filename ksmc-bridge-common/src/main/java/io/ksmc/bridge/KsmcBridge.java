package io.ksmc.bridge;

import io.ksmc.messaging.nats.NatsMessaging;
import io.ksmc.messaging.nats.Origin;
import io.ksmc.wire.Wire;
import io.ksmc.wire.bridge.BridgeSubjects;
import io.ksmc.wire.bridge.PlayerAction;
import io.ksmc.wire.bridge.PlayerInfo;
import io.ksmc.wire.bridge.ServiceInfo;
import io.ksmc.wire.bridge.ServiceReport;
import io.ksmc.wire.messaging.Identity;
import io.ksmc.wire.messaging.KeyValueApi;
import io.ksmc.wire.messaging.SignedValue;
import io.ksmc.wire.permissions.PermissionResolver;
import io.ksmc.wire.queue.QueueSettings;
import io.ksmc.wire.sanctions.SanctionList;
import io.ksmc.wire.messaging.Subscription;
import io.nats.client.Connection;
import io.nats.client.Dispatcher;
import java.nio.charset.Charset;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.security.spec.ECGenParameterSpec;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Cœur du bridge, commun à toutes les plateformes : connexion au cloud, registre des services,
 * enregistrement dynamique (proxies), routage des joueurs, suivi des joueurs, rapports d'état et actions.
 */
public final class KsmcBridge implements AutoCloseable {
    static final Charset UTF8 = Charset.forName("UTF-8");
    static final long REPORT_PERIOD_SECONDS = 5;
    static final long PLAYER_REFRESH_SECONDS = 10;
    /** Séries de métriques de plugins par rapport (au-delà : écartées et comptées). */
    static final int MAX_METRIC_SERIES = 1000;

    private static volatile KsmcBridge instance;

    private final BridgeEnv env;
    private final Platform platform;
    private final ServiceRegistry registry = new ServiceRegistry();
    private final Map<String, String> customProperties = new ConcurrentHashMap<String, String>();
    private final Map<String, PlayerInfo> players = new ConcurrentHashMap<String, PlayerInfo>();
    /** Proxies : joueurs de tout le réseau. */
    private final NetworkPlayers network = new NetworkPlayers(new NetworkPlayers.Ticker() {
        public long nanos() {
            return System.nanoTime();
        }
    });
    private final List<Subscription> subscriptions = new ArrayList<Subscription>();
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(new ThreadFactory() {
        public Thread newThread(Runnable r) {
            Thread t = new Thread(r, "ksmc-bridge");
            t.setDaemon(true);
            return t;
        }
    });
    /** {@code null} : ce service ne signe pas de joueurs. */
    private volatile String publicPlayerKey;
    private volatile NatsMessaging messaging;
    private volatile String state;
    private volatile String motdOverride;
    private volatile PluginApi pluginApi;
    private volatile boolean closed;
    private volatile String frozenReason;
    private final io.ksmc.plugin.MetricsRegistry metrics;
    private final NetworkPermissions permissions;
    private final NetworkSigns signs;
    private final NetworkSanctions sanctions;
    private final NetworkQueue queue;
    private final NetworkTablist tablist;
    private final NetworkParty party;
    private final AtomicBoolean permissionsNotice = new AtomicBoolean();

    public KsmcBridge(BridgeEnv env, Platform platform) {
        this.env = env;
        this.platform = platform;
        this.permissions = new NetworkPermissions(env.task, env.signingKey, new PermissionResolver.Clock() {
            public long millis() {
                return System.currentTimeMillis();
            }
        });
        this.signs = new NetworkSigns(this, env);
        this.sanctions = new NetworkSanctions(this, env);
        this.queue = new NetworkQueue(this, env, platform);
        this.tablist = new NetworkTablist(this, env, platform, new NetworkTablist.Players() {
            public List<PlayerInfo> all() {
                return networkPlayerList();
            }
        });
        this.party = new NetworkParty(this, env, platform, scheduler);
        this.metrics = new io.ksmc.plugin.MetricsRegistry(new Consumer<String>() {
            public void accept(String message) {
                platform.log(message);
            }
        });
        if (env.isProxy()) {
            registry.addListener(new ServiceRegistry.Listener() {
                public void changed(String name, ServiceInfo previous, ServiceInfo info) {
                    syncServer(name, previous, info);
                }
            });
        }
    }

    /** Instance du bridge du process courant (utilisée par l'API plugins), ou {@code null}. */
    public static KsmcBridge get() {
        return instance;
    }

    public BridgeEnv env() {
        return env;
    }

    public ServiceRegistry registry() {
        return registry;
    }

    public NatsMessaging messaging() {
        return messaging;
    }

    /** Démarre la connexion en arrière-plan (le serveur n'attend jamais le cloud). */
    public void start() {
        instance = this;
        if (!env.isManaged()) {
            platform.log("[ksmc] hors d'un service Ksmc : bridge inactif");
            return;
        }
        pluginApi = new PluginApi(this, platform);
        io.ksmc.plugin.Ksmc.register(pluginApi);
        scheduler.execute(new Runnable() {
            public void run() {
                connect();
            }
        });
    }

    void connect() {
        while (!closed && messaging == null) {
            try {
                Identity id = Identity.service(env.namespace, env.service, env.task, env.environment);
                NatsMessaging m = env.natsTokenFile != null
                        ? NatsMessaging.connectWithTokenFile(id, env.natsUrl, env.natsTokenFile)
                        : NatsMessaging.connect(id, env.natsUrl, env.natsUser, env.natsPassword);
                // Un Pod créé avant la v0.5 n'a pas la clé : il garde les entrées non vérifiées.
                if (env.signingKey != null) {
                    PublicKey controllerKey = SignedValue.publicKey(env.signingKey);
                    m.withVerification(controllerKey);
                    if (env.isProxy()) {
                        m.withPlayerKey(playerKey(), controllerKey);
                    }
                }
                messaging = m;
            } catch (Exception e) {
                platform.log("[ksmc] cloud injoignable (" + e.getMessage() + "), nouvel essai dans 5 s");
                sleep(5000);
            }
        }
        if (closed) {
            return;
        }
        subscriptions.add(messaging.keyValue(BridgeSubjects.SERVICES_BUCKET).watchWithCurrent(">",
                new KeyValueApi.Watcher() {
                    public void changed(KeyValueApi.Entry entry) {
                        registry.apply(entry);
                    }
                }));
        follow(permissions.entries, new Consumer<String>() {
            public void accept(String key) {
                permissionsChanged();
            }
        });
        follow(signs.entries, new Consumer<String>() {
            public void accept(String key) {
                // lus à chaque passage de l'affichage
            }
        });
        follow(sanctions.entries, new Consumer<String>() {
            public void accept(String key) {
                sanctionChanged(key);
            }
        });
        follow(queue.entries, new Consumer<String>() {
            public void accept(String key) {
                if (env.isProxy() && QueueSettings.SETTINGS_KEY.equals(key)) {
                    platform.moduleCommands(NetworkQueue.COMMANDS, queue.enabled());
                }
            }
        });
        follow(tablist.entries, new Consumer<String>() {
            public void accept(String key) {
                // lus au prochain rafraîchissement
            }
        });
        subscribePlayerActions();
        if (env.isProxy()) {
            subscriptions.add(messaging.keyValue(BridgeSubjects.PLAYERS_BUCKET).watchWithCurrent(">", new KeyValueApi.Watcher() {
                public void changed(KeyValueApi.Entry entry) {
                    network.apply(entry);
                }
            }));
            follow(party.entries, new Consumer<String>() {
                public void accept(String key) {
                    if (io.ksmc.wire.party.Party.SETTINGS_KEY.equals(key)) {
                        platform.moduleCommands(NetworkParty.COMMANDS, party.enabled());
                    }
                }
            });
            subscribeBroadcasts();
        }
        scheduler.scheduleAtFixedRate(new Runnable() {
            public void run() {
                report();
            }
        }, 0, REPORT_PERIOD_SECONDS, TimeUnit.SECONDS);
        if (env.isProxy()) {
            scheduler.scheduleAtFixedRate(new Runnable() {
                public void run() {
                    refreshPlayers();
                }
            }, PLAYER_REFRESH_SECONDS, PLAYER_REFRESH_SECONDS, TimeUnit.SECONDS);
            scheduler.scheduleAtFixedRate(new Runnable() {
                public void run() {
                    try {
                        queue.poll();
                    } catch (RuntimeException e) {
                        platform.log("[ksmc] file d'attente : " + e.getMessage());
                    }
                }
            }, NetworkQueue.POLL_SECONDS, NetworkQueue.POLL_SECONDS, TimeUnit.SECONDS);
        }
        scheduler.scheduleAtFixedRate(new Runnable() {
            public void run() {
                try {
                    tablist.tick(System.currentTimeMillis());
                } catch (RuntimeException e) {
                    platform.log("[ksmc] tablist : " + e);
                }
            }
        }, 1, 1, TimeUnit.SECONDS);
        PluginApi api = pluginApi;
        if (api != null) {
            api.connected(messaging);
        }
        platform.log("[ksmc] connecté au cloud (" + env.namespace + "/" + env.service + ")");
    }

    /** Clé de ce proxy, créée à sa première connexion et jamais enregistrée ; le controller la publie d'après les rapports. */
    private KeyPair playerKey() throws GeneralSecurityException {
        KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
        g.initialize(new ECGenParameterSpec("secp256r1"));
        KeyPair pair = g.generateKeyPair();
        publicPlayerKey = java.util.Base64.getEncoder().encodeToString(pair.getPublic().getEncoded());
        return pair;
    }

    /** Suit un bucket signé. Ces fonctions annexes n'empêchent jamais le bridge de démarrer : un échec est journalisé. */
    private void follow(final SignedEntries entries, final Consumer<String> changed) {
        try {
            subscriptions.add(messaging.keyValue(entries.bucket()).watchWithCurrent(">", new KeyValueApi.Watcher() {
                public void changed(KeyValueApi.Entry entry) {
                    if (entries.apply(entry.key, entry.valueAsString())) {
                        changed.accept(entry.key);
                    }
                }
            }));
        } catch (RuntimeException e) {
            platform.log("[ksmc] " + entries.bucket() + " indisponible : " + e.getMessage());
        }
    }

    /** Regroupe les changements rapprochés (chargement initial, suppression d'un groupe). */
    private void permissionsChanged() {
        if (closed || !permissionsNotice.compareAndSet(false, true)) {
            return;
        }
        scheduler.schedule(new Runnable() {
            public void run() {
                permissionsNotice.set(false);
                try {
                    platform.permissionsChanged();
                } catch (RuntimeException e) {
                    platform.log("[ksmc] permissions : " + e);
                }
            }
        }, 1, TimeUnit.SECONDS);
    }

    /** Permissions du réseau ; sans module ni cloud, ne se prononcent jamais. */
    public NetworkPermissions permissions() {
        return permissions;
    }

    /** Panneaux de connexion de cette task ; vides sans le module {@code signs}. */
    public NetworkSigns signs() {
        return signs;
    }

    /** Bannissements et mutes du réseau ; vides sans le module {@code sanctions}. */
    public NetworkSanctions sanctions() {
        return sanctions;
    }

    /** File d'attente des services pleins ; ne retient personne sans le module {@code queue}. */
    public NetworkQueue queue() {
        return queue;
    }

    /** Groupes d'amis ; sans effet sans le module {@code party}. */
    NetworkParty party() {
        return party;
    }

    /** Vrai pour une commande à exécuter par {@link #moduleCommand}. */
    public static boolean isModuleCommand(String name) {
        return NetworkSanctions.COMMANDS.contains(name) || NetworkQueue.COMMANDS.contains(name) || NetworkParty.COMMANDS.contains(name);
    }

    /** Permission exigée par une commande de module, ou {@code null} : ouverte à tous. */
    public static String commandPermission(String name) {
        return NetworkQueue.COMMANDS.contains(name) || NetworkParty.COMMANDS.contains(name) || "report".equals(name) ? null : NetworkCommands.PERMISSION_PREFIX + name;
    }

    /**
     * Exécute une commande annoncée par {@link Platform#moduleCommands} ; peut attendre la réponse du controller.
     *
     * @param uuid joueur, ou {@code null} pour la console
     */
    public List<String> moduleCommand(Router.Permissions perms, String uuid, String issuer, String name, String[] args) {
        if (NetworkParty.COMMANDS.contains(name)) {
            return party.execute(uuid, issuer, args);
        }
        return NetworkQueue.COMMANDS.contains(name) ? queue.execute(uuid, args) : sanctions.execute(perms, uuid, issuer, name, args);
    }

    private void sanctionChanged(String key) {
        if (!env.isProxy()) {
            return;
        }
        if (SanctionList.SETTINGS_KEY.equals(key)) {
            platform.moduleCommands(NetworkSanctions.COMMANDS, sanctions.commandsEnabled());
            for (String uuid : players.keySet()) { // bannissements reçus avant les réglages
                kickIfBanned(uuid);
            }
        } else if (key.startsWith(SanctionList.REPORT_KEY)) {
            String report = sanctions.newReport(key);
            for (String uuid : report == null ? java.util.Collections.<String>emptySet() : players.keySet()) {
                if (platform.hasPermission(uuid, NetworkSanctions.NOTIFY_PERMISSION)) {
                    platform.messagePlayer(uuid, report);
                }
            }
        } else if (key.startsWith("warn.")) {
            String uuid = key.substring("warn.".length());
            String warning = players.containsKey(uuid) ? sanctions.newWarning(uuid) : null;
            if (warning != null) {
                platform.messagePlayer(uuid, warning);
            }
        } else {
            kickIfBanned(key.substring(key.indexOf('.') + 1));
        }
    }

    /** Serveur actuel d'un joueur de ce proxy, ou {@code null}. */
    String serverOf(String uuid) {
        PlayerInfo p = players.get(uuid);
        return p == null ? null : p.server;
    }

    private void kickIfBanned(String uuid) {
        String banned = players.containsKey(uuid) ? sanctions.banMessage(uuid) : null;
        if (banned != null) {
            platform.kickPlayer(uuid, banned);
        }
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // ---- Proxies : enregistrement des serveurs ---------------------------------------------------

    void syncServer(String name, ServiceInfo previous, ServiceInfo info) {
        boolean wasRegistered = previous != null && Router.routable(previous);
        boolean shouldRegister = info != null && Router.routable(info);
        if (shouldRegister && (!wasRegistered || !info.host.equals(previous.host) || info.port != previous.port)) {
            if (wasRegistered) {
                platform.unregisterServer(name);
            }
            platform.registerServer(name, info.host, info.port);
        } else if (!shouldRegister && wasRegistered) {
            platform.unregisterServer(name);
        }
    }

    // ---- Proxies : routage -----------------------------------------------------------------------

    /** Serveur initial d'un joueur : forced host si défini, sinon fallback. {@code null} = aucun disponible. */
    public String initialServer(String uuid, String name, Router.Permissions perms, String virtualHost) {
        ServiceInfo s = queue.entrance(uuid, name, firstChoice(perms, virtualHost), perms);
        return s == null ? null : s.name;
    }

    private ServiceInfo firstChoice(Router.Permissions perms, String virtualHost) {
        String task = Router.forcedHostTask(env.properties(), virtualHost);
        if (task != null) {
            ServiceInfo s = Router.leastFilled(registry.all(), task);
            if (s != null) {
                return s;
            }
        }
        return Router.fallback(registry.all(), perms, null);
    }

    /** Serveur de repli après une expulsion de {@code from}. */
    public String fallbackAfterKick(Router.Permissions perms, String from) {
        ServiceInfo s = Router.fallback(registry.all(), perms, from);
        return s == null ? null : s.name;
    }

    /** Noms de la commande de retour au lobby ({@code ksmc.hub.commands}) ; vide : commande désactivée. */
    public List<String> hubCommands() {
        List<String> names = new ArrayList<String>();
        for (String part : env.property("ksmc.hub.commands", "hub,lobby,l").split(",")) {
            String name = part.trim().toLowerCase(java.util.Locale.ROOT);
            if (!name.isEmpty() && !names.contains(name)) {
                names.add(name);
            }
        }
        return names;
    }

    /**
     * Envoie le joueur sur le meilleur lobby (mêmes règles que le fallback), sauf s'il est déjà sur un lobby au moins aussi prioritaire.
     *
     * @param uuid joueur, ou {@code null} pour la console
     * @return message à afficher, ou {@code null} si le joueur est envoyé
     */
    public String hub(Router.Permissions perms, String uuid) {
        if (uuid == null) {
            return "&cCommande réservée aux joueurs.";
        }
        ServiceInfo target = Router.fallback(registry.all(), perms, null);
        String server = serverOf(uuid);
        ServiceInfo current = server == null ? null : registry.get(server);
        if (current != null && current.fallback && (target == null || current.fallbackPriority >= target.fallbackPriority)) {
            return env.property("ksmc.hub.already-message", "&eTu es déjà sur un lobby.");
        }
        return target != null && platform.sendPlayer(uuid, target.name) ? null : noFallbackMessage();
    }

    public boolean allowedToJoin(String playerName, Router.Permissions perms) {
        return Router.allowedDuringMaintenance(ownProperties(), playerName, perms);
    }

    /**
     * Propriétés actuelles de ce service : celles du registre (mises à jour à chaud par le controller, ex.
     * maintenance), sinon celles reçues au démarrage.
     */
    Map<String, String> ownProperties() {
        ServiceInfo self = registry.get(env.service);
        return self != null && self.properties != null && !self.properties.isEmpty() ? self.properties : env.properties();
    }

    public String maintenanceMessage() {
        return env.property("ksmc.maintenance.message", "Le réseau est en maintenance.");
    }

    public String noFallbackMessage() {
        return env.property("ksmc.no-fallback.message", "Aucun serveur disponible, réessaie dans un instant.");
    }

    /**
     * Joueurs affichés au ping : tout le réseau, ou les proxies de cette task avec
     * {@code ksmc.player-count.scope: task} (au moins ceux de ce proxy).
     */
    public int networkPlayers() {
        boolean task = "task".equals(ownProperties().get("ksmc.player-count.scope"));
        return Math.max(task ? registry.proxyPlayers(env.task) : registry.networkPlayers(), platform.onlinePlayers().size());
    }

    public int networkMaxPlayers() {
        Integer max = env.manifest.network == null ? null : env.manifest.network.maxPlayers;
        return max != null ? max : platform.maxPlayers();
    }

    // ---- Proxies : joueurs -----------------------------------------------------------------------

    /**
     * Admission d'un joueur (avant {@link #playerLogin}) : prend sa session réseau unique. Renvoie {@code null} si
     * la connexion est acceptée, sinon le message de refus. Cloud injoignable : acceptée (on ne bloque pas le jeu).
     */
    public String admitPlayer(String uuid, String name, int protocolVersion) {
        NatsMessaging m = messaging;
        if (m == null) {
            return null;
        }
        PlayerInfo p = new PlayerInfo();
        p.uuid = uuid;
        p.name = name;
        p.proxy = env.service;
        p.connectedAt = System.currentTimeMillis();
        p.protocolVersion = protocolVersion;
        try {
            SessionLock.Result r = sessionLock(m).acquire(p, ownProperties().get("ksmc.duplicate-login"));
            if (r.outcome == SessionLock.Outcome.ACCEPTED) {
                return null;
            }
            if (r.outcome == SessionLock.Outcome.REPLACE) {
                kickRemote(m, r.holder, r.heldUuid);
                sessionLock(m).takeOver(p);
                return null;
            }
            return duplicateLoginMessage();
        } catch (RuntimeException e) {
            platform.log("[ksmc] session de " + name + " non vérifiée : " + e.getMessage());
            return null;
        }
    }

    private SessionLock sessionLock(NatsMessaging m) {
        return new SessionLock(m.keyValue(BridgeSubjects.PLAYERS_BUCKET), new SessionLock.Liveness() {
            public boolean isRunning(String name) {
                ServiceInfo s = registry.get(name);
                return s != null && "proxy".equals(s.environment) && s.isRunning();
            }
        }, new SessionLock.Directory() {
            public List<PlayerInfo> players() {
                return networkPlayerList();
            }
        });
    }

    /** Expulse la session de {@code uuid} sur le proxy {@code holder} (attente de sa réponse, 3 s au plus). */
    private void kickRemote(NatsMessaging m, String holder, String uuid) {
        PlayerAction kick = PlayerAction.of(PlayerAction.Type.KICK, uuid);
        kick.text = replacedSessionMessage();
        try {
            m.connection().request(BridgeSubjects.playerRpc(env.namespace, holder), Wire.toJson(kick).getBytes(UTF8),
                    java.time.Duration.ofSeconds(3));
        } catch (Exception e) {
            // proxy muet : la session est reprise quand même, il expulsera le joueur à son prochain rafraîchissement
            platform.log("[ksmc] " + holder + " n'a pas expulsé " + uuid + " : " + e.getMessage());
        }
    }

    public String replacedSessionMessage() {
        return env.property("ksmc.duplicate-login.replaced-message", "Tu t'es connecté depuis un autre endroit.");
    }

    public String duplicateLoginMessage() {
        return env.property("ksmc.duplicate-login.message", "Tu es déjà connecté au réseau.");
    }

    public void playerLogin(String uuid, String name, int protocolVersion) {
        PlayerInfo p = new PlayerInfo();
        p.uuid = uuid;
        p.name = name;
        p.proxy = env.service;
        p.connectedAt = System.currentTimeMillis();
        p.protocolVersion = protocolVersion;
        players.put(uuid, p);
        publishPlayer("login", p);
        kickIfBanned(uuid); // banni entre son admission et maintenant
    }

    public void playerSwitch(String uuid, String name, String server) {
        PlayerInfo p = players.get(uuid);
        if (p == null) {
            playerLogin(uuid, name, 0);
            p = players.get(uuid);
        }
        p.server = server;
        queue.switched(uuid, server);
        party.switched(uuid, server);
        publishPlayer("switch", p);
    }

    public void playerDisconnect(String uuid) {
        queue.disconnected(uuid);
        PlayerInfo p = players.remove(uuid);
        if (p != null) {
            publishPlayer("disconnect", p);
        }
    }

    private void publishPlayer(String type, PlayerInfo p) {
        NatsMessaging m = messaging;
        if (m == null) {
            return;
        }
        try {
            m.connection().publish(BridgeSubjects.playerEvent(env.namespace, env.service, type), Wire.toJson(p).getBytes(UTF8));
            KeyValueApi kv = m.keyValue(BridgeSubjects.PLAYERS_BUCKET);
            if ("disconnect".equals(type)) {
                // la session a pu être reprise par un autre proxy (politique replace) : ne pas l'effacer
                if (env.service.equals(sessionLock(m).holder(p.uuid))) {
                    kv.delete(p.uuid);
                }
            } else {
                kv.put(p.uuid, Wire.toJson(p).getBytes(UTF8));
            }
        } catch (RuntimeException e) {
            platform.log("[ksmc] joueur " + p.name + " non publié : " + e.getMessage());
        }
    }

    /** Rafraîchit les entrées des joueurs (TTL côté cloud) : un proxy disparu voit ses joueurs expirer. */
    void refreshPlayers() {
        NatsMessaging m = messaging;
        if (m == null) {
            return;
        }
        try {
            KeyValueApi kv = m.keyValue(BridgeSubjects.PLAYERS_BUCKET);
            SessionLock lock = sessionLock(m);
            for (PlayerInfo p : players.values()) {
                String holder = lock.holder(p.uuid);
                if (holder != null && !holder.equals(env.service) && lock.isLive(holder)) {
                    // session reprise ailleurs sans que l'expulsion nous soit parvenue
                    players.remove(p.uuid);
                    platform.kickPlayer(p.uuid, replacedSessionMessage());
                    continue;
                }
                kv.put(p.uuid, Wire.toJson(p).getBytes(UTF8));
            }
        } catch (RuntimeException e) {
            platform.log("[ksmc] rafraîchissement des joueurs impossible : " + e.getMessage());
        }
    }

    // ---- Rapports d'état -------------------------------------------------------------------------

    public void setState(String state) {
        this.state = state;
        report();
    }

    public String state() {
        return state;
    }

    public void setProperty(String key, String value) {
        if (value == null) {
            customProperties.remove(key);
        } else {
            customProperties.put(key, value);
        }
        report();
    }

    /** Motd annoncé au cloud à la place de celui du serveur ({@code null} : celui du serveur). */
    public void setMotd(String motd) {
        this.motdOverride = motd;
        report();
    }

    public Map<String, String> properties() {
        return new LinkedHashMap<String, String>(customProperties);
    }

    /** Mémoire et GC de la JVM du serveur (le wrapper les expose sur /metrics). */
    static void jvm(ServiceReport r) {
        java.lang.management.MemoryUsage heap = java.lang.management.ManagementFactory.getMemoryMXBean()
                .getHeapMemoryUsage();
        r.heapUsedBytes = heap.getUsed();
        r.heapMaxBytes = heap.getMax() >= 0 ? heap.getMax() : null;
        long count = 0;
        long time = 0;
        for (java.lang.management.GarbageCollectorMXBean gc
                : java.lang.management.ManagementFactory.getGarbageCollectorMXBeans()) {
            count += Math.max(0, gc.getCollectionCount());
            time += Math.max(0, gc.getCollectionTime());
        }
        r.gcCount = count;
        r.gcTimeMillis = time;
    }

    /** Métriques des plugins de ce serveur (comptées même hors connexion, envoyées avec chaque rapport). */
    io.ksmc.plugin.MetricsRegistry metrics() {
        return metrics;
    }

    /** Recopie au plus {@code max} séries dans le rapport (déjà triées), le reste compté dans {@code metricsDropped}. */
    static void metrics(ServiceReport r, List<io.ksmc.plugin.MetricsRegistry.Sample> samples, int max) {
        if (samples.isEmpty()) {
            return;
        }
        List<io.ksmc.wire.bridge.MetricSample> out = new ArrayList<io.ksmc.wire.bridge.MetricSample>();
        for (io.ksmc.plugin.MetricsRegistry.Sample s : samples) {
            if (out.size() == max) {
                break;
            }
            io.ksmc.wire.bridge.MetricSample m = new io.ksmc.wire.bridge.MetricSample();
            m.name = s.name;
            m.tags = new LinkedHashMap<String, String>(s.tags);
            switch (s.type) {
                case COUNTER:
                    m.type = io.ksmc.wire.bridge.MetricSample.COUNTER;
                    m.value = s.value;
                    break;
                case GAUGE:
                    m.type = io.ksmc.wire.bridge.MetricSample.GAUGE;
                    m.value = s.value;
                    break;
                default:
                    m.type = io.ksmc.wire.bridge.MetricSample.TIMER;
                    m.count = s.count;
                    m.sum = s.sum;
            }
            out.add(m);
        }
        r.metrics = out;
        r.metricsDropped = samples.size() - out.size();
    }

    void report() {
        NatsMessaging m = messaging;
        if (m == null) {
            return;
        }
        try {
            ServiceReport r = new ServiceReport();
            r.service = env.service;
            r.onlinePlayers = platform.onlinePlayers().size();
            r.maxPlayers = platform.maxPlayers();
            r.motd = motdOverride != null ? motdOverride : platform.motd();
            r.tps = platform.tps();
            jvm(r);
            r.state = state;
            r.frozen = frozenReason;
            r.playerKey = publicPlayerKey;
            metrics(r, metrics.samples(), MAX_METRIC_SERIES);
            r.properties = new LinkedHashMap<String, String>(customProperties);
            m.connection().publish(BridgeSubjects.report(env.namespace, env.service), Wire.toJson(r).getBytes(UTF8));
        } catch (RuntimeException e) {
            platform.log("[ksmc] rapport non envoyé : " + e.getMessage());
        }
    }

    // ---- Chien de garde -------------------------------------------------------------------------

    /**
     * Chien de garde de ce proxy ({@code ksmc.watchdog.timeout-seconds}, défaut 30), ou {@code null} hors d'un
     * proxy géré ou avec {@code ksmc.watchdog.enabled: false}.
     */
    public Watchdog watchdog() {
        if (!env.isProxy() || !env.isManaged() || "false".equals(env.property("ksmc.watchdog.enabled", "true"))) {
            return null;
        }
        long timeout = 30;
        try {
            timeout = Long.parseLong(env.property("ksmc.watchdog.timeout-seconds", "30"));
        } catch (NumberFormatException ignored) {
            // défaut
        }
        return new Watchdog(Math.max(5, timeout) * 1000, new Watchdog.Clock() {
            public long millis() {
                return System.currentTimeMillis();
            }
        });
    }

    void log(String message) {
        platform.log(message);
    }

    /** Annonce le gel au cloud (rapport immédiat, champ {@code frozen}). */
    public void reportFrozen(String reason) {
        frozenReason = reason;
        report();
    }

    /** Signale au wrapper (fichier {@code .ksmc/frozen} du dossier du serveur) que ce proxy est figé. */
    public void markFrozen(String reason) {
        String dir = System.getenv("KSMC_SERVER_DIR");
        markFrozen(new java.io.File(dir == null ? "." : dir), reason);
    }

    void markFrozen(java.io.File serverDir, String reason) {
        java.io.File file = new java.io.File(serverDir, ".ksmc/frozen");
        try {
            file.getParentFile().mkdirs();
            java.io.Writer w = new java.io.OutputStreamWriter(new java.io.FileOutputStream(file), UTF8);
            try {
                w.write(System.currentTimeMillis() + " " + reason + "\n");
            } finally {
                w.close();
            }
        } catch (java.io.IOException e) {
            platform.log("[ksmc] état figé non écrit : " + e.getMessage());
        }
    }

    // ---- Arrêt : transfert des joueurs -----------------------------------------------------------

    /**
     * Prépare l'arrêt de ce proxy : attend que le Pod quitte le Service ({@code ksmc.transfer.delay-ms}), puis
     * renvoie pour chaque joueur un transfert ou une expulsion, à exécuter par la plateforme. Les joueurs
     * transférés quittent le registre local sans événement {@code disconnect} (ils restent sur le réseau) et leur
     * session est libérée pour le proxy qui les reçoit.
     */
    public List<TransferPlan.Step> drain(List<TransferPlan.Candidate> candidates) {
        Map<String, String> props = ownProperties();
        boolean other = otherProxyRunning();
        List<TransferPlan.Step> steps = TransferPlan.plan(candidates, other, props);
        boolean transfers = false;
        for (TransferPlan.Step s : steps) {
            transfers |= s.isTransfer();
        }
        if (transfers) {
            long delay = 1500;
            try {
                delay = Long.parseLong(env.property("ksmc.transfer.delay-ms", "1500"));
            } catch (NumberFormatException ignored) {
                // défaut
            }
            sleep(Math.max(0, delay));
        }
        NatsMessaging m = messaging;
        for (TransferPlan.Step s : steps) {
            if (!s.isTransfer()) {
                continue;
            }
            players.remove(s.uuid);
            if (m != null) {
                try {
                    if (env.service.equals(sessionLock(m).holder(s.uuid))) {
                        m.keyValue(BridgeSubjects.PLAYERS_BUCKET).delete(s.uuid);
                    }
                } catch (RuntimeException e) {
                    platform.log("[ksmc] session de " + s.uuid + " non libérée : " + e.getMessage());
                }
            }
        }
        return steps;
    }

    /** Vrai si un autre proxy {@code Running} de la même task peut recevoir les joueurs. */
    boolean otherProxyRunning() {
        for (ServiceInfo s : registry.byTask(env.task)) {
            if (!env.service.equals(s.name) && "proxy".equals(s.environment) && s.isRunning()) {
                return true;
            }
        }
        return false;
    }

    // ---- Commandes réseau ------------------------------------------------------------------------

    /** Commandes réseau de ce proxy ({@code /glist}, {@code /find}, {@code /send}, {@code /alert}). */
    public NetworkCommands commands() {
        return new NetworkCommands(new NetworkCommands.Network() {
            public List<PlayerInfo> players() {
                return networkPlayerList();
            }

            public java.util.Collection<ServiceInfo> services() {
                return registry.all();
            }

            public String act(String proxy, PlayerAction action) {
                return KsmcBridge.this.act(proxy, action);
            }

            public void broadcast(String text) {
                KsmcBridge.this.broadcast(text);
            }
        }, env.property("ksmc.alert.prefix", "&c[Annonce] &f"));
    }

    /** Fait exécuter une action par le proxy du joueur ; {@code ok} ou {@code error: ...}. */
    String act(String proxy, PlayerAction action) {
        if (env.service.equals(proxy)) {
            return execute(action);
        }
        try {
            io.nats.client.Message reply = connected().connection().request(
                    BridgeSubjects.playerRpc(env.namespace, proxy), Wire.toJson(action).getBytes(UTF8),
                    java.time.Duration.ofSeconds(5));
            return reply == null || reply.isStatusMessage() ? "error: proxy " + proxy + " did not answer"
                    : new String(reply.getData(), UTF8);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "error: interrupted";
        }
    }

    NatsMessaging connected() {
        NatsMessaging m = messaging;
        if (m == null) {
            throw new IllegalStateException("cloud injoignable");
        }
        return m;
    }

    /** Joueurs en ligne sur tout le réseau, d'après la copie locale de ce proxy ; ceux de ce proxy y sont toujours. */
    List<PlayerInfo> networkPlayerList() {
        connected();
        List<PlayerInfo> out = new ArrayList<PlayerInfo>();
        for (PlayerInfo p : network.all()) {
            if (!players.containsKey(p.uuid)) {
                out.add(p);
            }
        }
        out.addAll(players.values());
        return out;
    }

    // ---- Annonces réseau -------------------------------------------------------------------------

    /** Annonce {@code text} à tous les joueurs de tous les proxies du namespace (ce proxy compris). */
    public void broadcast(String text) {
        connected().connection().publish(BridgeSubjects.broadcast(env.namespace), text.getBytes(UTF8));
    }

    private void subscribeBroadcasts() {
        final Connection c = messaging.connection();
        final Dispatcher d = c.createDispatcher(msg -> {
            if (!Origin.isDirect(msg)) {
                return;
            }
            String text = new String(msg.getData(), UTF8);
            for (Platform.OnlinePlayer p : platform.onlinePlayers()) {
                platform.messagePlayer(p.uuid, text);
            }
        });
        d.subscribe(BridgeSubjects.broadcast(env.namespace));
        subscriptions.add(new Subscription() {
            public void close() {
                c.closeDispatcher(d);
            }
        });
    }

    // ---- Actions sur les joueurs -----------------------------------------------------------------

    private void subscribePlayerActions() {
        final Connection c = messaging.connection();
        final Dispatcher d = c.createDispatcher(msg -> {
            if (!Origin.isDirect(msg)) {
                return;
            }
            PlayerAction action = Wire.fromJson(new String(msg.getData(), UTF8), PlayerAction.class);
            String result = execute(action);
            if (msg.getReplyTo() != null) {
                c.publish(msg.getReplyTo(), result.getBytes(UTF8));
            }
        });
        d.subscribe(BridgeSubjects.playerRpc(env.namespace, env.service));
        subscriptions.add(new Subscription() {
            public void close() {
                c.closeDispatcher(d);
            }
        });
    }

    /** Exécute une action ; renvoie {@code ok} ou {@code error: ...}. */
    String execute(PlayerAction a) {
        boolean ok;
        switch (a.type) {
            case SEND:
                String target = a.targetService;
                if (target == null && a.targetTask != null) {
                    ServiceInfo s = Router.leastFilled(registry.all(), a.targetTask);
                    target = s == null ? null : s.name;
                }
                if (target == null) {
                    return "error: no running service for " + (a.targetTask != null ? "task " + a.targetTask : "target");
                }
                if (a.reserved) {
                    queue.allow(a.player, target);
                }
                ok = platform.sendPlayer(a.player, target);
                break;
            case KICK:
                ok = platform.kickPlayer(a.player, a.text == null ? "" : a.text);
                break;
            case MESSAGE:
                ok = platform.messagePlayer(a.player, a.text == null ? "" : a.text);
                break;
            case TITLE:
                ok = platform.titlePlayer(a.player, a.text == null ? "" : a.text, a.subtitle == null ? "" : a.subtitle);
                break;
            default:
                return "error: unknown action";
        }
        return ok ? "ok" : "error: player not found: " + a.player;
    }

    @Override
    public void close() {
        closed = true;
        PluginApi api = pluginApi;
        if (api != null) {
            io.ksmc.plugin.Ksmc.unregister(api);
            api.close();
        }
        scheduler.shutdownNow();
        for (Subscription s : subscriptions) {
            try {
                s.close();
            } catch (RuntimeException ignored) {
                // fermeture
            }
        }
        if (messaging != null) {
            messaging.close();
        }
        if (instance == this) {
            instance = null;
        }
    }
}
