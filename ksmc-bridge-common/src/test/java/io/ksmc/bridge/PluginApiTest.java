package io.ksmc.bridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.ksmc.messaging.nats.NatsMessaging;
import io.ksmc.plugin.CloudEventInfo;
import io.ksmc.plugin.Ksmc;
import io.ksmc.plugin.KsmcPluginApi;
import io.ksmc.plugin.Message;
import io.ksmc.plugin.ServiceQuery;
import io.ksmc.wire.Wire;
import io.ksmc.wire.bridge.BridgeSubjects;
import io.ksmc.wire.bridge.PlayerInfo;
import io.ksmc.wire.bridge.ServiceInfo;
import io.ksmc.wire.bridge.ServiceReport;
import io.ksmc.wire.manifest.ServiceManifest;
import io.ksmc.wire.messaging.ChannelMessage;
import io.ksmc.wire.messaging.CloudEvent;
import io.ksmc.wire.messaging.Identity;
import io.ksmc.wire.messaging.Target;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;

class PluginApiTest {
    static final java.security.KeyPair SIGNING = keyPair();
    static GenericContainer<?> nats;
    static String url;
    NatsMessaging controller;
    KsmcBridge bridge;
    /** Exécutions marquées comme « thread principal » par la plateforme de test. */
    final List<String> mainThreadRuns = new CopyOnWriteArrayList<>();

    @BeforeAll
    static void start() {
        nats = new GenericContainer<>("nats:2.11-alpine").withCommand("-js").withExposedPorts(4222);
        nats.start();
        url = "nats://" + nats.getHost() + ":" + nats.getMappedPort(4222);
    }

    @AfterAll
    static void stop() {
        nats.stop();
    }

    @BeforeEach
    void setUp() throws Exception {
        controller = NatsMessaging.connect(Identity.controller("prod"), url, null, null)
                .withSigning(SIGNING.getPrivate(), SIGNING.getPublic());
        controller.ensureInfrastructure("shared", "permissions", "signs", "sanctions", "queue", "tablist", "party");
        controller.ensureBucket(BridgeSubjects.SERVICES_BUCKET, Duration.ofMinutes(1));
        controller.ensureBucket(BridgeSubjects.PLAYERS_BUCKET, Duration.ofSeconds(30));
    }

    @AfterEach
    void tearDown() {
        if (bridge != null) {
            bridge.close();
        }
        controller.close();
    }

    KsmcPluginApi startBridge() {
        return startBridge("bedwars-1", "server", new FakePlatform());
    }

    KsmcPluginApi startBridge(String service, String environment, FakePlatform platform) {
        platform.main = r -> {
            mainThreadRuns.add(Thread.currentThread().getName());
            r.run();
        };
        BridgeEnv env = new BridgeEnv("prod", service, service.replaceAll("-\\d+$", ""), environment, url, null, null, new ServiceManifest());
        env.signingKey = java.util.Base64.getEncoder().encodeToString(SIGNING.getPublic().getEncoded());
        bridge = new KsmcBridge(env, platform);
        bridge.start();
        // Disponible dès l'activation du bridge, avant la connexion à NATS.
        return Ksmc.get();
    }

    static void await(java.util.function.BooleanSupplier c) throws InterruptedException {
        long end = System.currentTimeMillis() + 5000;
        while (!c.getAsBoolean()) {
            if (System.currentTimeMillis() > end) {
                throw new AssertionError("timeout");
            }
            Thread.sleep(20);
        }
    }

    static ServiceInfo svc(String name, String task, String state) {
        ServiceInfo s = new ServiceInfo();
        s.name = name;
        s.task = task;
        s.environment = "server";
        s.phase = "Running";
        s.host = "10.0.0.1";
        s.state = state;
        s.onlinePlayers = 3;
        return s;
    }

    void publish(ServiceInfo s) {
        controller.keyValue(BridgeSubjects.SERVICES_BUCKET).put(s.name, Wire.toJson(s).getBytes(StandardCharsets.UTF_8));
    }

    static java.security.KeyPair keyPair() {
        try {
            java.security.KeyPairGenerator g = java.security.KeyPairGenerator.getInstance("EC");
            g.initialize(new java.security.spec.ECGenParameterSpec("secp256r1"));
            return g.generateKeyPair();
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private void putPermission(String key, String json, long issuedAt) {
        putSigned("permissions", key, json, issuedAt);
    }

    private void putSigned(String bucket, String key, String json, long issuedAt) {
        controller.keyValue(bucket).put(key, io.ksmc.wire.messaging.SignedValue.sign(SIGNING.getPrivate(),
                bucket, key, json, issuedAt).getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void aProxySignsItsPlayersWithTheKeyItReports() throws Exception {
        List<io.ksmc.wire.bridge.ServiceReport> reports = new CopyOnWriteArrayList<>();
        controller.connection().createDispatcher(m -> reports.add(Wire.fromJson(new String(m.getData(), StandardCharsets.UTF_8),
                io.ksmc.wire.bridge.ServiceReport.class))).subscribe(BridgeSubjects.reports("prod"));
        controller.connection().flush(Duration.ofSeconds(2));
        startBridge("gate-7", "proxy", new FakePlatform());
        await(() -> !reports.isEmpty());
        bridge.playerLogin("uuid-signed", "Steve", 770);
        assertThat(controller.keyValue(BridgeSubjects.PLAYERS_BUCKET).get("uuid-signed")).as("clé pas encore publiée").isNull();

        ServiceInfo gate = svc("gate-7", "gate", null);
        gate.environment = "proxy";
        gate.playerKey = reports.get(0).playerKey;
        controller.keyValue(BridgeSubjects.SERVICES_BUCKET).put("gate-7", Wire.toJson(gate).getBytes(StandardCharsets.UTF_8));
        await(() -> controller.keyValue(BridgeSubjects.PLAYERS_BUCKET).get("uuid-signed") != null);
        assertThat(bridge.networkPlayerList()).extracting(x -> x.name).contains("Steve");
        bridge.playerDisconnect("uuid-signed");
        assertThat(controller.keyValue(BridgeSubjects.PLAYERS_BUCKET).get("uuid-signed")).isNull();
        controller.keyValue(BridgeSubjects.SERVICES_BUCKET).delete("gate-7");
    }

    @Test
    void signsFollowServicesAndAskTheProxyOfThePlayer() throws Exception {
        io.ksmc.wire.signs.SignInfo sign = new io.ksmc.wire.signs.SignInfo("bedwars", "world", 1, 2, 3, "signhub");
        putSigned("signs", "sign." + sign.id, Wire.toJson(sign), 10);
        startBridge();
        NetworkSigns signs = bridge.signs();
        await(() -> signs.update().size() == 1);
        assertThat(NetworkSigns.refusal(signs.update().get(0), p -> false)).contains("Aucun serveur");
        ServiceInfo lobby = svc("signhub-1", "signhub", null);
        lobby.maxPlayers = 10;
        publish(lobby);
        await(() -> signs.update().get(0).service != null);
        assertThat(NetworkSigns.refusal(signs.update().get(0), p -> false)).isNull();
        lobby.maintenance = true;
        publish(lobby);
        await(() -> signs.update().get(0).situation.equals("maintenance"));
        assertThat(NetworkSigns.refusal(signs.update().get(0), p -> false)).contains("maintenance");
        assertThat(NetworkSigns.refusal(signs.update().get(0), p -> p.equals("ksmc.maintenance.bypass"))).isNull();

        // envoi par le proxy qui héberge le joueur
        assertThat(signs.connect("uuid-sign", "signhub-1")).contains("proxy");
        controller.keyValue(BridgeSubjects.PLAYERS_BUCKET).put("uuid-sign",
                "{\"uuid\":\"uuid-sign\",\"proxy\":\"proxy-1\"}".getBytes(StandardCharsets.UTF_8));
        List<String> asked = new CopyOnWriteArrayList<>();
        controller.connection().createDispatcher(m -> {
            asked.add(new String(m.getData(), StandardCharsets.UTF_8));
            controller.connection().publish(m.getReplyTo(), "ok".getBytes(StandardCharsets.UTF_8));
        }).subscribe(BridgeSubjects.playerRpc("prod", "proxy-1"));
        controller.connection().flush(Duration.ofSeconds(3));
        assertThat(signs.connect("uuid-sign", "signhub-1")).isNull();
        assertThat(asked).singleElement().asString().contains("\"targetService\":\"signhub-1\"").contains("SEND");

        // création en jeu : réponse du module transmise telle quelle
        assertThat(signs.create("world", 1, 2, 3, "x")).contains("module signs");
        controller.channels().subscribe("ksmc-signs", m -> m.reply(m.message.equals("create") ? "task inconnue : x" : "ok"));
        controller.connection().flush(Duration.ofSeconds(3));
        assertThat(signs.create("world", 1, 2, 3, "x")).isEqualTo("task inconnue : x");
        assertThat(signs.remove("world", 1, 2, 3)).isNull();
    }

    private static String ban(String uuid, long expiresAt) {
        io.ksmc.wire.sanctions.Sanction s = new io.ksmc.wire.sanctions.Sanction();
        s.id = "abc";
        s.type = io.ksmc.wire.sanctions.Sanction.Type.BAN;
        s.uuid = uuid;
        s.reason = "triche";
        s.expiresAt = expiresAt;
        return Wire.toJson(s);
    }

    @Test
    void proxiesRefuseAndKickBannedPlayersAndAskTheModule() throws Exception {
        FakePlatform platform = new FakePlatform();
        startBridge("gate-1", "proxy", platform);
        NetworkSanctions sanctions = bridge.sanctions();
        bridge.playerLogin("u-online", "Bob", 47);
        putSigned("sanctions", "ban.u-online", ban("u-online", 0), 10);
        putSigned("sanctions", "ban.u-short", ban("u-short", System.currentTimeMillis() + 1500), 10);
        controller.keyValue("sanctions").put("ban.u-forged", ban("u-forged", 0).getBytes(StandardCharsets.UTF_8));
        Thread.sleep(300);
        assertThat(sanctions.banMessage("u-online")).as("module inactif").isNull();
        assertThat(sanctions.execute(p -> true, "console", "ban", new String[] {"Bob"}).toString()).contains("désactivées");

        putSigned("sanctions", "settings", "{}", 10);
        await(() -> platform.calls.stream().anyMatch(c -> c.startsWith("kick u-online") && c.contains("triche")));
        assertThat(platform.calls).contains("commands ban true");
        assertThat(sanctions.banMessage("u-online")).contains("jamais").contains("abc");
        assertThat(sanctions.banMessage("u-short")).isNotNull();
        assertThat(sanctions.banMessage("u-forged")).isNull();
        assertThat(sanctions.muteMessage("u-online")).isNull();
        await(() -> sanctions.banMessage("u-short") == null); // terme évalué sans le controller

        assertThat(sanctions.execute(p -> false, "Eve", "ban", new String[] {"Bob"}).toString()).contains("permission");
        List<String> asked = new CopyOnWriteArrayList<>();
        controller.connection().createDispatcher(m -> {
            asked.add(new String(m.getData(), StandardCharsets.UTF_8));
            controller.connection().publish(m.getReplyTo(), (io.ksmc.messaging.nats.Origin.isRequest(m)
                    ? "{\"error\":\"joueur jamais vu\"}" : "?").getBytes(StandardCharsets.UTF_8));
        }).subscribe(BridgeSubjects.moduleRequest("prod", "sanctions", "gate-1"));
        controller.connection().flush(Duration.ofSeconds(3));
        assertThat(sanctions.execute(p -> p.equals("ksmc.command.ban"), "Alice", "ban", new String[] {"Bob", "7d", "triche", "x"}))
                .containsExactly("&cjoueur jamais vu");
        assertThat(asked).singleElement().asString().contains("\"duration\":\"7d\"").contains("\"reason\":\"triche x\"")
                .contains("\"issuer\":\"Alice\"");

        putSigned("sanctions", "settings", null, 11);
        await(() -> platform.calls.contains("commands ban false"));
        assertThat(sanctions.banMessage("u-online")).as("module désactivé").isNull();
    }

    @Test
    void fullServicesHoldPlayersUntilTheModuleGrantsASlot() throws Exception {
        FakePlatform platform = new FakePlatform();
        controller.keyValue("queue").delete("settings"); // laissés par un autre test
        controller.keyValue("queue").delete("waiting.qalone");
        startBridge("gate-2", "proxy", platform);
        ServiceInfo full = svc("qbw-1", "qbw", null);
        full.onlinePlayers = 10;
        full.maxPlayers = 10;
        publish(full);
        ServiceInfo hub = svc("qhub-1", "qhub", null);
        hub.fallback = true;
        hub.onlinePlayers = 10;
        hub.maxPlayers = 10;
        publish(hub);
        await(() -> bridge.registry().get("qbw-1") != null && bridge.registry().get("qhub-1") != null);
        NetworkQueue queue = bridge.queue();
        assertThat(queue.hold("u1", "Bob", "qhub-1", "qbw-1", p -> false)).as("module inactif").isFalse();
        putSigned("queue", "settings", Wire.toJson(new io.ksmc.wire.queue.QueueSettings()), 10);
        await(() -> platform.calls.contains("commands queue true"));

        assertThat(queue.hold("u1", "Bob", null, "qbw-1", p -> false)).as("connexion au réseau").isFalse();
        assertThat(queue.hold("u1", "Bob", "x-1", "qhub-1", p -> false)).as("lobby plein").isFalse();
        assertThat(queue.hold("u1", "Bob", "qhub-1", "qbw-1", p -> p.equals("ksmc.queue.bypass"))).isFalse();
        List<String> asked = new CopyOnWriteArrayList<>();
        java.util.concurrent.atomic.AtomicReference<String> reply = new java.util.concurrent.atomic.AtomicReference<>(
                "{\"tickets\":{\"u1\":{\"position\":2,\"size\":3}}}");
        controller.connection().createDispatcher(m -> {
            asked.add(new String(m.getData(), StandardCharsets.UTF_8));
            controller.connection().publish(m.getReplyTo(), reply.get().getBytes(StandardCharsets.UTF_8));
        }).subscribe(BridgeSubjects.moduleRequest("prod", "queue", "gate-2"));
        controller.connection().flush(Duration.ofSeconds(3));
        assertThat(queue.hold("u1", "Bob", "qhub-1", "qbw-1", p -> p.equals("ksmc.queue.priority"))).isTrue();
        await(() -> platform.calls.stream().anyMatch(c -> c.startsWith("message u1") && c.contains("position &f2&e/3")));
        assertThat(asked.get(0)).contains("\"priority\":true").contains("\"task\":\"qbw\"");

        // place accordée : l'envoi passe, même si le registre dit encore « plein » ; un retour au lobby garde l'attente
        reply.set("{\"tickets\":{\"u1\":{\"position\":1,\"size\":3,\"service\":\"qbw-1\"}}}");
        await(() -> platform.calls.contains("send u1 qbw-1"));
        reply.set("{\"tickets\":{}}");
        assertThat(queue.hold("u1", "Bob", "qhub-1", "qbw-1", p -> false)).isFalse();
        bridge.playerSwitch("u1", "Bob", "qhub-1");
        assertThat(queue.execute("u1", new String[0]).toString()).contains("position");
        bridge.playerSwitch("u1", "Bob", "qbw-1");
        assertThat(queue.execute("u1", new String[0]).toString()).contains("aucune file");
        await(() -> asked.get(asked.size() - 1).contains("\"waiting\":[]")); // place libérée pour les suivants

        // file existante : un nouveau venu attend aussi quand le service a une place
        full.onlinePlayers = 9;
        publish(full);
        putSigned("queue", "waiting.qbw", "true", 10);
        await(() -> bridge.registry().get("qbw-1").onlinePlayers == 9
                && queue.hold("u2", "Eve", "qhub-1", "qbw-1", p -> false));
        assertThat(queue.execute("u2", new String[] {"leave"}).toString()).contains("quitté");
        assertThat(queue.execute("u2", new String[] {"leave"}).toString()).contains("aucune file");
    }

    @Test
    void tablistShowsNetworkTextsAndGroupPrefixes() throws Exception {
        FakePlatform platform = new FakePlatform();
        platform.players.add(new Platform.OnlinePlayer("tab-1", "Alice", "tabgame-1", 47));
        startBridge("gate-5", "proxy", platform);
        publish(svc("tabgame-1", "tabgame", null));
        io.ksmc.wire.permissions.PermissionGroup staff = new io.ksmc.wire.permissions.PermissionGroup();
        staff.name = "tab-staff";
        staff.priority = 50;
        staff.prefix = "&c[Staff] ";
        putSigned("permissions", "group.tab-staff", Wire.toJson(staff), 10);
        io.ksmc.wire.permissions.PermissionPlayer alice = new io.ksmc.wire.permissions.PermissionPlayer();
        alice.uuid = "tab-1";
        alice.groups.add(new io.ksmc.wire.permissions.PermissionPlayer.Membership("tab-staff", 0));
        putSigned("permissions", "player.tab-1", Wire.toJson(alice), 10);
        controller.keyValue("players").put("tab-2", "{}".getBytes(StandardCharsets.UTF_8));

        io.ksmc.wire.tablist.TablistSettings s = new io.ksmc.wire.tablist.TablistSettings();
        s.header = List.of("{player} {ping}", "{online:tabgame} {inconnu}");
        s.footer = List.of("{server} {task} {proxy} {max}");
        s.refreshSeconds = 1;
        putSigned("tablist", "settings", Wire.toJson(s), 10);
        await(() -> platform.calls.contains("tab tab-1 Alice 42\n3 {inconnu}|tabgame-1 tabgame gate-5 20"));
        await(() -> platform.calls.stream().anyMatch(c -> c.startsWith("names tab-1")
                && c.contains(" tab-1=&c[Staff] {player}@50") && c.contains(" tab-2={player}@0")));

        putSigned("tablist", "settings", null, 20); // module désactivé : l'affichage d'origine revient, une seule fois
        await(() -> platform.calls.contains("tab tab-1 null|null") && platform.calls.contains("names tab-1"));
        int calls = platform.calls.size();
        Thread.sleep(1500);
        assertThat(platform.calls).hasSize(calls);
    }

    @Test
    void tablistAddsThePlayersOfOtherServers() throws Exception {
        FakePlatform platform = new FakePlatform();
        platform.players.add(new Platform.OnlinePlayer("net-1", "Alice", "tabgame-1", 47));
        startBridge("gate-6", "proxy", platform);
        publish(svc("tabgame-1", "tabgame", null));
        for (String[] perm : new String[][] {{"net-hidden", "ksmc.tablist.hidden"}, {"net-admin", "*"}}) {
            io.ksmc.wire.permissions.PermissionPlayer player = new io.ksmc.wire.permissions.PermissionPlayer();
            player.uuid = perm[0];
            player.permissions.add(new io.ksmc.wire.permissions.PermissionEntry(perm[1], true, null, 0));
            putSigned("permissions", "player." + perm[0], Wire.toJson(player), 10);
        }
        onServer("net-2", "Bob", "tabgame-1");
        onServer("net-3", "Zoe", "ailleurs-1");
        onServer("net-4", "Carl", null);
        onServer("net-hidden", "Vanish", "ailleurs-1");
        onServer("net-admin", "Chef", "ailleurs-1");

        io.ksmc.wire.tablist.TablistSettings s = new io.ksmc.wire.tablist.TablistSettings();
        s.otherServersFormat = "{prefix}{player} &8{server} {task}";
        s.refreshSeconds = 1;
        putSigned("tablist", "settings", Wire.toJson(s), 30);
        // même serveur : déjà dans la liste ; sans serveur ou caché : absent ; « * » ne cache pas
        await(() -> platform.calls.stream().anyMatch(c -> c.startsWith("others net-1 ")
                && c.contains(" Chef={player} &8ailleurs-1 -@0") && c.contains(" Zoe={player} &8ailleurs-1 -@0")));
        assertThat(platform.calls).noneMatch(c -> c.startsWith("others") && (c.contains("Vanish") || c.contains("Bob") || c.contains("Carl")));
        putSigned("tablist", "settings", null, 40);
        await(() -> platform.calls.contains("others net-1"));
        controller.keyValue("tablist").delete("settings"); // sa date fausserait l'autre test de la liste
        for (String player : List.of("net-2", "net-3", "net-4", "net-hidden", "net-admin")) {
            controller.keyValue("players").delete(player);
        }
    }

    @Test
    void serversOfTheChosenTasksShowTheSidebar() throws Exception {
        FakePlatform platform = new FakePlatform();
        platform.players.add(new Platform.OnlinePlayer("side-1", "Alice", null, 0));
        startBridge("sidegame-1", "server", platform);
        publish(svc("sidegame-1", "sidegame", null));
        ServiceInfo gate = svc("sidegate-1", "sidegate", null);
        gate.environment = "proxy";
        gate.maxPlayers = 700;
        publish(gate);
        io.ksmc.wire.tablist.TablistSettings s = new io.ksmc.wire.tablist.TablistSettings();
        s.sidebarTitle = "&b{task}";
        s.sidebar = List.of("{player} {server}", "", "{max} {online:sidegame} {ping}");
        s.sidebarTasks = List.of("sidegame");
        s.refreshSeconds = 1;
        putSigned("tablist", "settings", Wire.toJson(s), 50);
        await(() -> platform.calls.contains("sidebar side-1 &bsidegame[Alice sidegame-1, , 700 3 {ping}]"));
        assertThat(platform.calls).as("la liste reste aux proxies").noneMatch(c -> c.startsWith("tab ") || c.startsWith("names "));

        s.sidebarTasks = List.of("lobby");
        putSigned("tablist", "settings", Wire.toJson(s), 51);
        await(() -> platform.calls.contains("sidebar side-1 null[]"));
        controller.keyValue("tablist").delete("settings");
        controller.keyValue("services").delete("sidegame-1");
        controller.keyValue("services").delete("sidegate-1");
    }

    private void onServer(String uuid, String name, String server) {
        io.ksmc.wire.bridge.PlayerInfo p = new io.ksmc.wire.bridge.PlayerInfo();
        p.uuid = uuid;
        p.name = name;
        p.proxy = "autre-1";
        p.server = server;
        controller.keyValue("players").put(uuid, Wire.toJson(p).getBytes(StandardCharsets.UTF_8));
    }

    /** Le NATS de test est partagé : ces entrées fausseraient les autres tests. */
    @org.junit.jupiter.api.AfterEach
    void forgetQueueAndPartyEntries() {
        for (String service : List.of("room-1", "entry-1", "entry-2", "pgame-1", "plobby-1", "tabgame-1")) {
            controller.keyValue("services").delete(service);
        }
        for (String player : List.of("chef", "ami", "tab-2")) {
            controller.keyValue("players").delete(player);
        }
    }

    @Test
    void proxiesShowNewReportsToTheStaffAndWarningsToThePlayer() throws Exception {
        FakePlatform platform = new FakePlatform();
        startBridge("gate-8", "proxy", platform);
        bridge.playerLogin("staff-1", "Mod", 47);
        bridge.playerLogin("joueur-1", "Bob", 47);
        putSigned("sanctions", "settings", "{}", 40);
        await(() -> bridge.sanctions().commandsEnabled());
        io.ksmc.wire.sanctions.Report r = new io.ksmc.wire.sanctions.Report();
        r.id = "r1";
        r.player = "Bob";
        r.reason = "&ktriche";
        r.server = "lobby-1";
        r.createdAt = System.currentTimeMillis() - 60_000;
        putSigned("sanctions", "report.r0", Wire.toJson(r), 40); // ancien : pas réannoncé au démarrage d'un proxy
        r.createdAt = System.currentTimeMillis();
        putSigned("sanctions", "report.r1", Wire.toJson(r), 40);
        io.ksmc.wire.sanctions.Sanction w = new io.ksmc.wire.sanctions.Sanction();
        w.type = io.ksmc.wire.sanctions.Sanction.Type.WARN;
        w.uuid = "joueur-1";
        w.reason = "spam";
        w.createdAt = r.createdAt;
        putSigned("sanctions", "warn.joueur-1", Wire.toJson(w), 40);
        await(() -> platform.calls.stream().anyMatch(c -> c.startsWith("message joueur-1") && c.contains("spam")));
        assertThat(platform.calls.stream().filter(c -> c.contains("Signalement"))).singleElement().asString()
                .startsWith("message staff-1").contains("Bob", "lobby-1").doesNotContain("&k");

        NetworkSanctions sanctions = bridge.sanctions();
        assertThat(sanctions.execute(p -> false, "joueur-1", "Bob", "reports", new String[0]).toString()).contains("permission");
        assertThat(sanctions.execute(p -> true, "staff-1", "Mod", "reports", new String[0])).hasSize(3);
        assertThat(sanctions.execute(p -> false, null, "console", "report", new String[] {"Bob", "x"}).toString()).contains("joueurs");
        assertThat(sanctions.execute(p -> false, "joueur-1", "Bob", "report", new String[] {"Bob"}).toString()).contains("Usage");
        for (String key : List.of("settings", "report.r0", "report.r1", "warn.joueur-1")) {
            putSigned("sanctions", key, null, 41);
        }
        controller.keyValue("players").delete("staff-1");
        controller.keyValue("players").delete("joueur-1");
        await(() -> !bridge.sanctions().commandsEnabled());
    }

    private static ServiceInfo filled(String name, String task, int online, int max, boolean fallback) {
        ServiceInfo s = svc(name, task, null);
        s.onlinePlayers = online;
        s.maxPlayers = max;
        s.fallback = fallback;
        return s;
    }

    @Test
    void fullNetworkSendsNewPlayersToTheWaitingRoom() throws Exception {
        FakePlatform platform = new FakePlatform();
        startBridge("gate-6", "proxy", platform);
        NetworkQueue queue = bridge.queue();
        publish(filled("room-1", "room", 0, 100, false));
        publish(filled("entry-1", "entry", 10, 10, true));
        await(() -> bridge.registry().get("room-1") != null && bridge.registry().get("entry-1") != null);
        ServiceInfo full = bridge.registry().get("entry-1");
        putSigned("queue", "settings", Wire.toJson(new io.ksmc.wire.queue.QueueSettings()), 30);
        await(queue::enabled);
        assertThat(queue.entrance("n1", "Ana", full, p -> false).name).as("sans salle d'attente : comme avant").isEqualTo("entry-1");

        io.ksmc.wire.queue.QueueSettings s = new io.ksmc.wire.queue.QueueSettings();
        s.waitingTask = "room";
        putSigned("queue", "settings", Wire.toJson(s), 31);
        await(() -> queue.isWaitingRoom(bridge.registry().get("room-1")));
        assertThat(queue.entrance("n1", "Ana", full, p -> p.equals("ksmc.queue.bypass")).name).isEqualTo("entry-1");
        assertThat(queue.entrance("n1", "Ana", full, p -> false).name).isEqualTo("room-1");
        queue.switched("n1", "room-1");
        assertThat(queue.execute("n1", new String[] {"leave"}).toString()).contains("entrée du réseau");
        assertThat(queue.hold("n1", "Ana", "room-1", "entry-1", p -> false)).as("ne double pas les autres").isTrue();

        publish(filled("entry-2", "entry", 0, 10, true));
        await(() -> bridge.registry().get("entry-2") != null);
        assertThat(queue.entrance("n2", "Bob", full, p -> false).name).as("un autre lobby a de la place").isEqualTo("entry-2");
        queue.switched("n1", "entry-1");
        assertThat(queue.execute("n1", new String[0]).toString()).contains("aucune file");
        putSigned("queue", "settings", null, 32);
        await(() -> !queue.enabled());
    }

    @Test
    void partyFollowsItsLeader() throws Exception {
        FakePlatform platform = new FakePlatform();
        startBridge("gate-7", "proxy", platform);
        publish(filled("pgame-1", "pgame", 0, 10, false));
        publish(filled("plobby-1", "plobby", 0, 10, true));
        await(() -> bridge.registry().get("pgame-1") != null && bridge.registry().get("plobby-1") != null);
        bridge.playerLogin("chef", "Ana", 47);
        bridge.playerLogin("ami", "Bob", 47);
        assertThat(bridge.moduleCommand(p -> false, "chef", "Ana", "party", new String[] {"list"}).toString()).contains("désactivés");

        putSigned("party", "settings", Wire.toJson(new io.ksmc.wire.party.Party.Settings()), 10);
        io.ksmc.wire.party.Party party = new io.ksmc.wire.party.Party();
        party.leader = "chef";
        party.members.put("chef", "Ana");
        party.members.put("ami", "Bob");
        party.members.put("parti", "Cid");
        putSigned("party", "party.chef", Wire.toJson(party), 10);
        await(() -> bridge.party().size("chef") == 3 && platform.calls.contains("commands party true"));
        assertThat(bridge.moduleCommand(p -> false, "ami", "Bob", "party", new String[] {"list"}).toString()).contains("Ana", "chef", "Bob");

        bridge.playerSwitch("ami", "Bob", "pgame-1");
        bridge.playerSwitch("chef", "Ana", "plobby-1");
        bridge.playerSwitch("ami", "Bob", "plobby-1");
        bridge.playerSwitch("chef", "Ana", "pgame-1");
        await(() -> platform.calls.contains("send ami pgame-1"));
        assertThat(platform.calls).as("ni vers le lobby, ni à la suite d'un simple membre")
                .doesNotContain("send ami plobby-1", "send chef pgame-1");
        putSigned("party", "party.chef", null, 11);
        putSigned("party", "settings", null, 11);
        await(() -> !bridge.party().enabled());
    }

    @Test
    void withoutAnswerTheProxySendsPlayersItself() throws Exception {
        FakePlatform platform = new FakePlatform();
        controller.keyValue("queue").delete("settings"); // laissés par un autre test
        controller.keyValue("queue").delete("waiting.qalone");
        startBridge("gate-3", "proxy", platform);
        ServiceInfo open = svc("qalone-1", "qalone", null);
        open.onlinePlayers = 9;
        open.maxPlayers = 10;
        publish(open);
        putSigned("queue", "settings", Wire.toJson(new io.ksmc.wire.queue.QueueSettings()), 20);
        putSigned("queue", "waiting.qalone", "true", 20);
        await(() -> bridge.registry().get("qalone-1") != null
                && bridge.queue().hold("u5", "Bob", "qhub-9", "qalone-1", p -> false));
        bridge.queue().hold("u6", "Eve", "qhub-9", "qalone-1", p -> false);
        long end = System.currentTimeMillis() + 16_000;
        while (!platform.calls.contains("send u5 qalone-1") && System.currentTimeMillis() < end) {
            Thread.sleep(100);
        }
        assertThat(platform.calls).contains("send u5 qalone-1").doesNotContain("send u6 qalone-1");
    }

    @Test
    void permissionsComeFromSignedEntriesOnlyAndNeverGoBackInTime() throws Exception {
        String uuid = "11111111-1111-1111-1111-111111111111";
        putPermission("group.vip", "{\"priority\":5,\"prefix\":\"&6\",\"permissions\":[{\"permission\":\"fly.*\",\"value\":true}]}", 10);
        io.ksmc.plugin.Permissions p = startBridge().permissions();
        assertThat(p.check(uuid, "fly.use")).isEqualTo(io.ksmc.plugin.Permissions.Result.UNDEFINED);
        putPermission("player." + uuid, "{\"groups\":[{\"group\":\"vip\"}]}", 10);
        await(() -> p.check(uuid, "fly.use") == io.ksmc.plugin.Permissions.Result.ALLOWED);
        assertThat(p.groups(uuid)).containsExactly("vip");
        assertThat(p.prefix(uuid)).isEqualTo("&6");
        assertThat(p.suffix(uuid)).isEmpty();

        // retrait, puis entrée inventée, puis rejeu de l'ancienne valeur : le joueur ne récupère rien
        putPermission("player." + uuid, null, 11);
        await(() -> p.groups(uuid).isEmpty());
        controller.keyValue("permissions").put("group.evil", "{\"isDefault\":true,\"permissions\":[{\"permission\":\"*\",\"value\":true}]}"
                .getBytes(StandardCharsets.UTF_8));
        putPermission("player." + uuid, "{\"groups\":[{\"group\":\"vip\"}]}", 10);
        putPermission("group.last", "{\"isDefault\":true}", 12);
        await(() -> p.groups(uuid).contains("last"));
        assertThat(p.groups(uuid)).containsExactly("last");
        assertThat(p.check(uuid, "fly.use")).isEqualTo(io.ksmc.plugin.Permissions.Result.UNDEFINED);
    }

    @Test
    void entryPointIsAvailableOnlyWhileTheBridgeRuns() {
        KsmcPluginApi api = startBridge();
        assertThat(api.currentService().name()).isEqualTo("bedwars-1");
        assertThat(api.currentService().task()).isEqualTo("bedwars");
        assertThat(api.currentService().heapUsedBytes()).isPositive();
        assertThat(api.currentService().gcCount()).isNotNull();

        bridge.close();
        bridge = null;
        assertThat(Ksmc.isAvailable()).isFalse();
        assertThatThrownBy(Ksmc::get).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void servicesCanBeQueriedByTaskAndState() throws Exception {
        publish(svc("bedwars-2", "bedwars", "LOBBY"));
        publish(svc("bedwars-3", "bedwars", "INGAME"));
        ServiceInfo lobby = svc("lobby-1", "lobby", null);
        lobby.heapUsedBytes = 400L << 20;
        lobby.heapMaxBytes = 1024L << 20;
        publish(lobby);
        KsmcPluginApi api = startBridge();
        await(() -> api.services().size() == 3);

        assertThat(api.services(ServiceQuery.task("bedwars").state("LOBBY")))
                .extracting(s -> s.name() + "@" + s.host() + ":" + s.onlinePlayers()).containsExactly("bedwars-2@10.0.0.1:3");
        assertThat(api.tasks()).extracting(t -> t.name() + "=" + t.services() + "/" + t.onlinePlayers())
                .containsExactly("bedwars=2/6", "lobby=1/3");
        assertThat(api.service("lobby-1").isRunning()).isTrue();
        assertThat(api.service("lobby-1").heapUsedBytes()).isEqualTo(400L << 20);
        assertThat(api.service("lobby-1").heapMaxBytes()).isEqualTo(1024L << 20);
        assertThat(api.service("bedwars-2").heapUsedBytes()).isNull();
    }

    @Test
    void stateAndPropertiesAreReportedToTheController() throws Exception {
        List<ServiceReport> reports = new CopyOnWriteArrayList<>();
        controller.connection().createDispatcher(m -> reports.add(Wire.fromJson(
                new String(m.getData(), StandardCharsets.UTF_8), ServiceReport.class))).subscribe(BridgeSubjects.reports("prod"));
        KsmcPluginApi api = startBridge();
        await(api::isConnected);

        api.state().setState("LOBBY");
        api.state().setProperty("map", "Desert");
        api.state().setMotd("Bedwars !");

        await(() -> reports.stream().anyMatch(r -> "LOBBY".equals(r.state) && "Desert".equals(r.properties.get("map"))
                && "Bedwars !".equals(r.motd)));
        assertThat(api.state().properties()).containsEntry("map", "Desert");
    }

    @Test
    void channelSubscriptionMadeBeforeConnectionReceivesAndReplies() throws Exception {
        KsmcPluginApi api = startBridge();
        List<Message> received = new CopyOnWriteArrayList<>();
        api.channels().subscribe("party", m -> {
            received.add(m);
            return m.reply("pong", "{\"size\":4}");
        });
        await(api::isConnected);

        ChannelMessage reply = controller.channels().request(ChannelMessage.of("party", "ping")
                .target(Target.service("bedwars-1")), 3000).get(5, TimeUnit.SECONDS);

        assertThat(reply.message).isEqualTo("pong");
        assertThat(reply.data.getAsJsonObject().get("size").getAsInt()).isEqualTo(4);
        assertThat(received).singleElement().satisfies(m -> assertThat(m.message()).isEqualTo("ping"));
    }

    @Test
    void requestsAreAsynchronousAndCompleteOnTheMainThread() throws Exception {
        controller.channels().subscribe("stats", m -> m.reply("42"));
        KsmcPluginApi api = startBridge();
        await(api::isConnected);
        mainThreadRuns.clear();

        Message reply = api.channels().request("controller", "stats", "players", null, 3000).get(5, TimeUnit.SECONDS);

        assertThat(reply.message()).isEqualTo("42");
        assertThat(mainThreadRuns).isNotEmpty();
    }

    @Test
    void eventsKeyValueAndPlayers() throws Exception {
        KsmcPluginApi api = startBridge();
        List<CloudEventInfo> events = new CopyOnWriteArrayList<>();
        api.events().subscribe("service.*", events::add);
        List<String> watched = new CopyOnWriteArrayList<>();
        api.keyValue("shared").watch(">", (k, v) -> watched.add(k + "=" + v));
        await(api::isConnected);
        Thread.sleep(200);

        controller.events().publish(CloudEvent.of("service.started", "lobby-9"));
        await(() -> events.stream().anyMatch(e -> e.subject().equals("lobby-9")));

        api.keyValue("shared").put("season", "3").get(5, TimeUnit.SECONDS);
        assertThat(api.keyValue("shared").get("season").get(5, TimeUnit.SECONDS)).isEqualTo("3");
        await(() -> watched.contains("season=3"));

        PlayerInfo steve = new PlayerInfo();
        steve.uuid = "uuid-1";
        steve.name = "Steve";
        steve.proxy = "proxy-1";
        steve.server = "bedwars-1";
        controller.keyValue(BridgeSubjects.PLAYERS_BUCKET).put("uuid-1", Wire.toJson(steve).getBytes(StandardCharsets.UTF_8));
        assertThat(api.players().get(5, TimeUnit.SECONDS)).extracting(p -> p.name() + "@" + p.server())
                .containsExactly("Steve@bedwars-1");
        assertThat(api.player("steve").get(5, TimeUnit.SECONDS).uuid()).isEqualTo("uuid-1");
        assertThat(api.player("nobody").get(5, TimeUnit.SECONDS)).isNull();
    }
}
