package io.ksmc.controller.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.fabric8.kubernetes.api.model.PodBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.server.mock.EnableKubernetesMockClient;
import io.fabric8.kubernetes.client.utils.Serialization;
import io.ksmc.api.model.CloudService;
import io.ksmc.api.model.Ksmc;
import io.ksmc.controller.bridge.BridgeHub;
import io.ksmc.controller.internal.InternalApi;
import io.ksmc.controller.internal.PodIdentity;
import io.ksmc.messaging.nats.NatsMessaging;
import io.ksmc.messaging.nats.Origin;
import io.ksmc.messaging.nats.ServicePermissions;
import io.ksmc.messaging.nats.Subjects;
import io.ksmc.wire.Wire;
import io.ksmc.wire.bridge.BridgeSubjects;
import io.ksmc.wire.messaging.ChannelMessage;
import io.ksmc.wire.messaging.CloudEvent;
import io.ksmc.wire.messaging.EventFilter;
import io.ksmc.wire.messaging.Identity;
import io.ksmc.wire.messaging.KeyValueApi;
import io.ksmc.wire.messaging.SignedValue;
import io.ksmc.wire.messaging.MessagingException;
import io.ksmc.wire.messaging.Target;
import io.nats.client.Connection;
import io.nats.client.Message;
import io.nats.client.Nats;
import io.nats.client.Options;
import io.nats.client.api.AckPolicy;
import io.nats.client.api.ConsumerConfiguration;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.images.builder.Transferable;

/** Contre un vrai serveur NATS de la version du chart : droits accordés à chaque service par le controller. */
@EnableKubernetesMockClient(crud = true)
class NatsAuthCalloutTest {
    KubernetesClient client;
    static final Map<String, Identity> TOKENS = Map.of(
            "t-lobby", Identity.service("prod", "lobby-1", "lobby", "server"),
            "t-game", Identity.service("prod", "game-1", "game", "server"),
            "t-proxy", Identity.service("prod", "proxy-1", "proxy", "proxy"));
    static GenericContainer<?> nats;
    static String url;
    static NKey key;
    static NatsMessaging controller;
    final List<NatsMessaging> open = new CopyOnWriteArrayList<>();

    @BeforeAll
    static void start() throws Exception {
        NKey.Generated pair = NKey.generate();
        key = NKey.of(pair.privateKey(), pair.publicKey());
        nats = new GenericContainer<>("nats:2.15.1-alpine").withCopyToContainer(Transferable.of("""
                jetstream {}
                authorization {
                  users: [{user: controller, password: secret}]
                  auth_callout {issuer: %s, auth_users: [controller]}
                }
                """.formatted(pair.publicKey())), "/etc/ksmc.conf").withCommand("-c", "/etc/ksmc.conf").withExposedPorts(4222);
        nats.start();
        url = "nats://" + nats.getHost() + ":" + nats.getMappedPort(4222);
        controller = connectController();
        controller.ensureInfrastructure("shared", "permissions");
        controller.ensureBucket(BridgeSubjects.SERVICES_BUCKET, Duration.ofMinutes(5));
        controller.ensureBucket(BridgeSubjects.PLAYERS_BUCKET, Duration.ofMinutes(5));
    }

    static NatsMessaging connectController() throws Exception {
        Connection c = Nats.connect(new Options.Builder().server(url).userInfo("controller", "secret").build());
        new NatsAuthCallout(key, t -> Optional.ofNullable(TOKENS.get(t)), Clock.systemUTC()).attach(c);
        c.flush(Duration.ofSeconds(3));
        return NatsMessaging.wrap(Identity.controller("prod"), c);
    }

    @AfterAll
    static void stop() {
        controller.close();
        nats.stop();
    }

    @AfterEach
    void close() {
        open.forEach(NatsMessaging::close);
    }

    NatsMessaging service(String token) throws Exception {
        NatsMessaging m = NatsMessaging.connectWithToken(TOKENS.get(token), url, token::toCharArray);
        open.add(m);
        return m;
    }

    static void await(BooleanSupplier condition) throws InterruptedException {
        for (int i = 0; i < 100 && !condition.getAsBoolean(); i++) {
            Thread.sleep(50);
        }
        assertThat(condition.getAsBoolean()).isTrue();
    }

    static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    /** Sujets reçus par le controller après les publications de {@code from}. */
    static List<String> received(NatsMessaging from, String... subjects) throws Exception {
        List<String> seen = new CopyOnWriteArrayList<>();
        var d = controller.connection().createDispatcher(m -> seen.add(m.getSubject())).subscribe("ksmc.>");
        controller.connection().flush(Duration.ofSeconds(3));
        for (String s : subjects) {
            from.connection().publish(s, bytes("{}"));
        }
        from.connection().flush(Duration.ofSeconds(3));
        controller.connection().flush(Duration.ofSeconds(3));
        Thread.sleep(200);
        controller.connection().closeDispatcher(d);
        return seen;
    }

    @Test
    void aServiceOnlyPublishesItsOwnReport() throws Exception {
        assertThat(received(service("t-lobby"), BridgeSubjects.report("prod", "lobby-1"), BridgeSubjects.report("prod", "game-1"),
                BridgeSubjects.report("test", "lobby-1"), BridgeSubjects.playerEvent("prod", "lobby-1", "login"),
                BridgeSubjects.broadcast("prod"), Subjects.command("prod", "game-1"), Subjects.event("prod", "service.deleted")))
                .containsExactly(BridgeSubjects.report("prod", "lobby-1"));
    }

    @Test
    void aProxyOnlyPublishesItsOwnPlayerEvents() throws Exception {
        assertThat(received(service("t-proxy"), BridgeSubjects.playerEvent("prod", "proxy-1", "login"),
                BridgeSubjects.playerEvent("prod", "proxy-2", "login"), BridgeSubjects.broadcast("prod")))
                .containsExactly(BridgeSubjects.playerEvent("prod", "proxy-1", "login"), BridgeSubjects.broadcast("prod"));
    }

    @Test
    void theBridgeAndPluginApiKeepWorking() throws Exception {
        NatsMessaging lobby = service("t-lobby");
        NatsMessaging proxy = service("t-proxy");
        // clé-valeur : lecture, écriture, surveillance, liste
        List<String> watched = new CopyOnWriteArrayList<>();
        lobby.keyValue("shared").watchWithCurrent(">", e -> watched.add(e.key));
        proxy.keyValue("shared").put("season", bytes("3"));
        assertThat(lobby.keyValue("shared").get("season").valueAsString()).isEqualTo("3");
        await(() -> watched.contains("season"));
        lobby.keyValue("shared").delete("season");
        proxy.keyValue(BridgeSubjects.PLAYERS_BUCKET).put("uuid-1", bytes("{}"));
        assertThat(lobby.connection().keyValue(Subjects.bucket("prod", BridgeSubjects.PLAYERS_BUCKET)).keys())
                .contains("uuid-1");
        // seuls les proxies écrivent les joueurs, seul le controller écrit les services
        assertThatThrownBy(() -> lobby.keyValue(BridgeSubjects.PLAYERS_BUCKET).put("uuid-1", bytes("x")))
                .isInstanceOf(MessagingException.class);
        assertThatThrownBy(() -> proxy.keyValue(BridgeSubjects.SERVICES_BUCKET).put("game-1", bytes("x")))
                .isInstanceOf(MessagingException.class);
        // requête et réponse entre services
        proxy.channels().subscribe("chat", m -> ChannelMessage.of("chat", "pong"));
        proxy.connection().flush(Duration.ofSeconds(3));
        assertThat(lobby.channels().request(ChannelMessage.of("chat", "ping").target(Target.service("proxy-1")), 3000)
                .get(5, TimeUnit.SECONDS).message).isEqualTo("pong");
        // événements cloud
        List<String> events = new CopyOnWriteArrayList<>();
        lobby.events().subscribe(EventFilter.type("service.*"), e -> events.add(e.type));
        controller.events().publish(CloudEvent.of("service.ready", "game-1"));
        await(() -> events.contains("service.ready"));
    }

    @Test
    void aServiceCannotListenToOthers() throws Exception {
        NatsMessaging lobby = service("t-lobby");
        List<String> seen = new CopyOnWriteArrayList<>();
        for (String s : List.of("_INBOX.>", ServicePermissions.inboxPrefix("game-1") + ">", NatsAuthCallout.SUBJECT,
                "ksmc.>", Subjects.command("prod", "game-1"), "ksmc.prod.ch.chat.service.game-1")) {
            lobby.connection().createDispatcher(m -> seen.add(s)).subscribe(s);
        }
        lobby.connection().flush(Duration.ofSeconds(3));
        service("t-game");
        controller.connection().publish(Subjects.command("prod", "game-1"), bytes("stop"));
        controller.connection().publish("ksmc.prod.ch.chat.service.game-1", bytes("{}"));
        controller.connection().publish(ServicePermissions.inboxPrefix("game-1") + "x", bytes("{}"));
        controller.connection().flush(Duration.ofSeconds(3));
        Thread.sleep(300);
        assertThat(seen).isEmpty();
    }

    /** Le module connaît l'émetteur avec certitude : ni usurpation, ni réponse détournée, ni relais. */
    @Test
    void moduleRequestsProveTheirSender() throws Exception {
        for (String[] s : new String[][] {{"lobby-1", "lobby", "SERVER"}, {"proxy-1", "proxy", "PROXY"}}) {
            var svc = new io.ksmc.api.model.CloudService();
            svc.getMetadata().setName(s[0]);
            svc.getMetadata().setNamespace("prod");
            svc.setSpec(new io.ksmc.api.model.CloudServiceSpec());
            svc.getSpec().task = s[1];
            svc.getSpec().environment = io.ksmc.api.model.Environment.valueOf(s[2]);
            client.resource(svc).create();
        }
        var descriptor = new io.ksmc.api.module.ModuleDescriptor();
        descriptor.id = "sanctions";
        List<AutoCloseable> onDisable = new CopyOnWriteArrayList<>();
        var registry = (io.ksmc.api.module.Registry) java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[] {io.ksmc.api.module.Registry.class}, (p, m, args) -> {
                    if (m.getName().equals("onDisable")) {
                        onDisable.add((AutoCloseable) args[0]);
                    }
                    return null;
                });
        var ctx = new io.ksmc.controller.module.DefaultModuleContext(descriptor, registry, () -> null, null, client, "prod",
                () -> controller, java.nio.file.Path.of("unused")).withSigning(() -> controller, null);
        List<io.ksmc.api.module.ServiceRequest> handled = new CopyOnWriteArrayList<>();
        ctx.serviceRequests(r -> {
            handled.add(r);
            return "vu " + r.service();
        });
        controller.connection().flush(Duration.ofSeconds(3));

        NatsMessaging proxy = service("t-proxy");
        NatsMessaging lobby = service("t-lobby");
        String own = BridgeSubjects.moduleRequest("prod", "sanctions", "proxy-1");
        Message reply = proxy.connection().request(Origin.request(own, "ban"), Duration.ofSeconds(5));
        assertThat(new String(reply.getData(), StandardCharsets.UTF_8)).isEqualTo("vu proxy-1");
        assertThat(handled).singleElement().satisfies(r -> {
            assertThat(r.fromProxy()).isTrue();
            assertThat(r.task()).isEqualTo("proxy");
        });
        lobby.connection().request(Origin.request(BridgeSubjects.moduleRequest("prod", "sanctions", "lobby-1"), "ban"),
                Duration.ofSeconds(5));
        assertThat(handled).hasSize(2).last().satisfies(r -> assertThat(r.fromProxy()).isFalse());

        // au nom du proxy : refusé par NATS ; par la réponse du proxy ou par un relais du serveur : écarté
        lobby.connection().request(Origin.request(own, "ban"), Duration.ofMillis(500));
        proxy.channels().subscribe("echo", m -> m.reply(m.message));
        proxy.connection().flush(Duration.ofSeconds(3));
        lobby.connection().publish(Subjects.channel("prod", "echo", Target.service("proxy-1")), own,
                bytes(Wire.toJson(ChannelMessage.of("echo", "ban"))));
        String kv = Subjects.bucket("prod", "shared");
        lobby.connection().jetStream().publish(Origin.request("$KV." + kv + ".req", "ban"));
        lobby.connection().publish("$JS.API.DIRECT.GET.KV_" + kv + ".$KV." + kv + ".req", own, new byte[0]);
        // réponse demandée ailleurs que dans sa boîte : ignorée, sinon le controller écrirait à la place du service
        proxy.connection().publish(own, BridgeSubjects.report("prod", "lobby-1"), Origin.request(own, "ban").getHeaders(), bytes("ban"));
        Thread.sleep(500);
        assertThat(handled).hasSize(2);

        for (AutoCloseable c : onDisable) {
            c.close();
        }
        assertThat(proxy.connection().request(Origin.request(own, "ban"), Duration.ofMillis(500)))
                .satisfiesAnyOf(m -> assertThat(m).isNull(), m -> assertThat(m.isStatusMessage()).isTrue());
    }

    /**
     * Les droits ne suffisent pas : un service peut faire publier le serveur ou un autre composant à sa place. Les
     * destinataires reconnaissent ces messages et ne les prennent pas pour des commandes.
     */
    @Test
    void relayedMessagesAreNotTakenForCommands() throws Exception {
        NatsMessaging lobby = service("t-lobby");
        String target = Subjects.command("prod", "game-1");
        List<Message> received = new CopyOnWriteArrayList<>();
        var d = controller.connection().createDispatcher(received::add).subscribe(target);
        controller.connection().flush(Duration.ofSeconds(3));
        String kv = Subjects.bucket("prod", "shared");
        Message forged = Origin.command("$KV." + kv + ".payload", "op attacker");
        lobby.connection().jetStream().publish(forged);

        lobby.connection().jetStreamManagement().addOrUpdateConsumer("KV_" + kv, ConsumerConfiguration.builder()
                .name("relay").deliverSubject(target).ackPolicy(AckPolicy.None).build());
        await(() -> received.size() >= 1);
        lobby.connection().publish("$JS.API.DIRECT.GET.KV_" + kv + ".$KV." + kv + ".payload", target, new byte[0]);
        await(() -> received.stream().anyMatch(m -> !m.isJetStream()));
        service("t-proxy").channels().subscribe("chat", m -> ChannelMessage.of("chat", "pong"));
        Thread.sleep(200);
        int before = received.size();
        lobby.connection().publish(Subjects.channel("prod", "chat", Target.service("proxy-1")), target,
                bytes(Wire.toJson(ChannelMessage.of("chat", "ping"))));
        await(() -> received.size() > before);
        assertThat(received).noneMatch(Origin::isCommand);

        controller.connection().publish(Origin.command(target, "list"));
        await(() -> received.stream().anyMatch(Origin::isCommand));
        controller.connection().closeDispatcher(d);
        lobby.connection().jetStreamManagement().deleteConsumer("KV_" + kv, "relay");
    }

    /** NATS refuse l'écriture directe, mais un relais JetStream passe : seule la signature protège les permissions. */
    @Test
    void onlyTheControllerCanWritePermissions() throws Exception {
        NatsMessaging lobby = service("t-lobby");
        assertThatThrownBy(() -> lobby.keyValue("permissions").put("player.x", bytes("{}")))
                .isInstanceOf(MessagingException.class);
        SigningKey signing = SigningKey.generate();
        KeyValueApi signed = new SignedKeyValue(controller.keyValue("permissions"), "permissions", signing, Clock.systemUTC());
        signed.put("player.x", bytes("{\"name\":\"x\"}"));
        String genuine = lobby.keyValue("permissions").get("player.x").valueAsString();
        assertThat(SignedValue.open(signing.publicKey, "permissions", "player.x", genuine).payload).isEqualTo("{\"name\":\"x\"}");

        String kv = Subjects.bucket("prod", "shared");
        String victim = "$KV." + Subjects.bucket("prod", "permissions") + ".player.";
        // valeur inventée sur x, vraie valeur de x recopiée sur y
        lobby.keyValue("shared").put("forged", bytes("{\"permissions\":[]}"));
        lobby.keyValue("shared").put("copied", bytes(genuine));
        lobby.connection().publish("$JS.API.DIRECT.GET.KV_" + kv + ".$KV." + kv + ".forged", victim + "x", new byte[0]);
        lobby.connection().publish("$JS.API.DIRECT.GET.KV_" + kv + ".$KV." + kv + ".copied", victim + "y", new byte[0]);
        await(() -> !genuine.equals(controller.keyValue("permissions").get("player.x").valueAsString())
                && controller.keyValue("permissions").get("player.y") != null);
        for (String key : List.of("player.x", "player.y")) {
            assertThat(SignedValue.open(signing.publicKey, "permissions", key,
                    lobby.keyValue("permissions").get(key).valueAsString())).isNull();
            assertThat(signed.get(key)).isNull();
        }
        // réécriture puis suppression, elle aussi signée ; les dates ne reculent jamais
        signed.put("player.x", bytes("{}"));
        long written = SignedValue.open(signing.publicKey, "permissions", "player.x",
                lobby.keyValue("permissions").get("player.x").valueAsString()).issuedAt;
        new SignedKeyValue(controller.keyValue("permissions"), "permissions", signing,
                Clock.fixed(java.time.Instant.EPOCH, java.time.ZoneOffset.UTC)).delete("player.x");
        SignedValue deleted = SignedValue.open(signing.publicKey, "permissions", "player.x",
                lobby.keyValue("permissions").get("player.x").valueAsString());
        assertThat(deleted.payload).isNull();
        assertThat(deleted.issuedAt).isGreaterThan(written);
        assertThat(signed.get("player.x")).isNull();
    }

    /** Lecture directe d'une clé de {@code shared} : le serveur NATS répond, en-têtes compris, sur un sujet interdit au service. */
    static void relay(NatsMessaging from, String key, String target) throws Exception {
        String kv = Subjects.bucket("prod", "shared");
        from.connection().publish("$JS.API.DIRECT.GET.KV_" + kv + ".$KV." + kv + "." + key, target, new byte[0]);
        from.connection().flush(Duration.ofSeconds(3));
        Thread.sleep(300);
    }

    @Test
    void forgedAndReplayedEventsAreIgnored() throws Exception {
        SigningKey signing = SigningKey.generate();
        NatsMessaging signer = NatsMessaging.wrap(Identity.controller("prod"), controller.connection())
                .withSigning(signing.privateKey, signing.publicKey);
        NatsMessaging lobby = service("t-lobby").withVerification(signing.publicKey);
        List<String> plugin = new CopyOnWriteArrayList<>();
        List<String> module = new CopyOnWriteArrayList<>();
        List<String> unchecked = new CopyOnWriteArrayList<>();
        lobby.events().subscribe(EventFilter.type("forge.*"), e -> plugin.add(e.type + " " + e.subject));
        signer.events().subscribe(EventFilter.type("forge.*"), e -> module.add(e.type + " " + e.subject));
        controller.events().subscribe(EventFilter.type("forge.*"), e -> unchecked.add(e.type + " " + e.subject));
        signer.events().publish(CloudEvent.of("forge.ready", "game-1"));
        await(() -> plugin.size() == 1 && module.size() == 1);

        // inventé ; vrai événement sous un autre type ; vrai événement rejoué
        lobby.keyValue("shared").put("event", bytes(Wire.toJson(CloudEvent.of("forge.deleted", "game-1"))));
        relay(lobby, "event", Subjects.event("prod", "forge.deleted"));
        var genuine = lobby.connection().jetStreamManagement()
                .getLastMessage(Subjects.eventStream("prod"), Subjects.event("prod", "forge.ready"));
        lobby.connection().jetStream().publish("$KV." + Subjects.bucket("prod", "shared") + ".copy", genuine.getHeaders(),
                genuine.getData());
        relay(lobby, "copy", Subjects.event("prod", "forge.stopped"));
        relay(lobby, "copy", Subjects.event("prod", "forge.ready"));
        // les relais ont bien écrit dans le stream : un lecteur sans clé les voit
        await(() -> unchecked.size() == 4);

        signer.events().publish(CloudEvent.of("forge.ready", "game-2"));
        await(() -> plugin.size() >= 2 && module.size() >= 2);
        assertThat(plugin).containsExactly("forge.ready game-1", "forge.ready game-2");
        assertThat(module).isEqualTo(plugin);
    }

    @Test
    void forgedServiceEntriesAreIgnored() throws Exception {
        SigningKey signing = SigningKey.generate();
        KeyValueApi signed = NatsMessaging.wrap(Identity.controller("prod"), controller.connection())
                .withSigning(signing.privateKey, signing.publicKey).keyValue(BridgeSubjects.SERVICES_BUCKET);
        NatsMessaging proxy = service("t-proxy").withVerification(signing.publicKey);
        NatsMessaging lobby = service("t-lobby");
        KeyValueApi raw = controller.keyValue(BridgeSubjects.SERVICES_BUCKET);
        List<String> seen = new CopyOnWriteArrayList<>();
        proxy.keyValue(BridgeSubjects.SERVICES_BUCKET).watchWithCurrent(">", e -> seen.add(e.key + "=" + e.valueAsString()));
        String genuine = "{\"name\":\"game-1\",\"host\":\"10.0.0.1\"}";
        signed.put("game-1", bytes(genuine));
        await(() -> seen.size() == 1);
        // un bridge d'avant la signature lit toujours les champs
        assertThat(raw.get("game-1").valueAsString()).contains("\"host\":\"10.0.0.1\"");

        String services = "$KV." + Subjects.bucket("prod", "services") + ".";
        // ancienne valeur signée, recopiée plus tard sur game-1 (rejeu) et sur game-2 (autre clé)
        lobby.keyValue("shared").put("old", bytes(raw.get("game-1").valueAsString()));
        signed.put("game-1", bytes(genuine.replace("10.0.0.1", "10.0.0.2")));
        await(() -> seen.size() == 2);
        relay(lobby, "old", services + "game-1");
        relay(lobby, "old", services + "game-2");
        assertThat(raw.get("game-2")).isNotNull();
        // adresse inventée, puis marqueur de suppression
        lobby.keyValue("shared").put("fake", bytes("{\"name\":\"game-1\",\"host\":\"6.6.6.6\",\"signed\":\"a.1.{}\"}"));
        relay(lobby, "fake", services + "game-1");
        assertThat(raw.get("game-1").valueAsString()).contains("6.6.6.6");
        assertThat(signed.get("game-1")).isNull();
        lobby.keyValue("shared").delete("fake");
        relay(lobby, "fake", services + "game-1");
        assertThat(raw.get("game-1")).isNull();

        // la vraie suppression passe, même après la fausse, et n'est écrite qu'une fois
        signed.delete("game-1");
        long revision = raw.get("game-1").revision;
        signed.delete("game-1");
        assertThat(raw.get("game-1").revision).isEqualTo(revision);
        assertThat(signed.get("game-1")).isNull();
        await(() -> seen.size() >= 3);
        assertThat(seen).containsExactly("game-1=" + genuine, "game-1=" + genuine.replace("10.0.0.1", "10.0.0.2"), "game-1=null");
    }

    private static java.security.KeyPair playerKey() throws Exception {
        var g = java.security.KeyPairGenerator.getInstance("EC");
        g.initialize(new java.security.spec.ECGenParameterSpec("secp256r1"));
        return g.generateKeyPair();
    }

    private static byte[] player(String proxy, String server) {
        return bytes("{\"uuid\":\"u\",\"name\":\"Steve\",\"proxy\":\"" + proxy + "\",\"server\":\"" + server + "\"}");
    }

    /** Publie un proxy comme le fait le controller ; {@code key} {@code null} : proxy d'avant la signature. */
    private static void announce(KeyValueApi services, String name, java.security.KeyPair key) {
        io.ksmc.wire.bridge.ServiceInfo info = new io.ksmc.wire.bridge.ServiceInfo();
        info.name = name;
        info.environment = "proxy";
        info.playerKey = key == null ? null : java.util.Base64.getEncoder().encodeToString(key.getPublic().getEncoded());
        services.put(name, bytes(Wire.toJson(info)));
    }

    @Test
    void forgedPlayerEntriesAreIgnored() throws Exception {
        SigningKey signing = SigningKey.generate();
        NatsMessaging signer = NatsMessaging.wrap(Identity.controller("prod"), controller.connection())
                .withSigning(signing.privateKey, signing.publicKey);
        KeyValueApi services = signer.keyValue(BridgeSubjects.SERVICES_BUCKET);
        java.security.KeyPair key = playerKey();
        NatsMessaging proxy = service("t-proxy").withVerification(signing.publicKey).withPlayerKey(key, signing.publicKey);
        String name = proxy.identity().sender.name;
        announce(services, name, key);
        announce(services, "old-1", null);
        NatsMessaging lobby = service("t-lobby");
        KeyValueApi raw = controller.keyValue(BridgeSubjects.PLAYERS_BUCKET);
        KeyValueApi written = proxy.keyValue(BridgeSubjects.PLAYERS_BUCKET);
        KeyValueApi read = signer.keyValue(BridgeSubjects.PLAYERS_BUCKET);
        List<String> seen = new CopyOnWriteArrayList<>();
        read.watchWithCurrent(">", e -> seen.add(e.key + "=" + e.valueAsString()));
        String players = "$KV." + Subjects.bucket("prod", BridgeSubjects.PLAYERS_BUCKET) + ".";

        written.put("steve", player(name, "lobby-1"));
        await(() -> seen.size() == 1);
        assertThat(read.get("steve").valueAsString()).isEqualTo(new String(player(name, "lobby-1"), StandardCharsets.UTF_8));
        // un proxy d'avant la signature lit toujours les champs
        assertThat(raw.get("steve").valueAsString()).contains("\"server\":\"lobby-1\"");
        KeyValueApi shared = lobby.keyValue("shared");
        shared.put("old", bytes(raw.get("steve").valueAsString()));

        // inventée, recopiée sous un autre joueur, puis suppression falsifiée d'un joueur en ligne
        shared.put("fake", player(name, "piege-1"));
        relay(lobby, "fake", players + "alex");
        relay(lobby, "old", players + "bob");
        assertThat(raw.get("alex")).isNotNull();
        assertThat(raw.get("bob")).isNotNull();
        assertThat(read.get("alex")).isNull();
        assertThat(read.get("bob")).isNull();
        assertThat(signer.entries(BridgeSubjects.PLAYERS_BUCKET)).extracting(e -> e.key).containsExactly("steve");
        // une fausse entrée n'empêche pas de se connecter
        written.update("alex", player(name, "lobby-1"), 0);
        await(() -> seen.size() == 2);
        assertThatThrownBy(() -> written.update("alex", player(name, "lobby-1"), 0)).hasMessageContaining("alex");

        shared.put("gone", bytes("x"));
        shared.delete("gone");
        relay(lobby, "gone", players + "steve");
        assertThat(raw.get("steve")).isNull();
        // le proxy rafraîchit, puis libère la session : l'ancienne entrée ne revient pas
        written.put("steve", player(name, "lobby-2"));
        written.delete("steve");
        await(() -> seen.size() == 4);
        relay(lobby, "old", players + "steve");
        assertThat(raw.get("steve")).isNotNull();
        assertThat(read.get("steve")).isNull();

        // proxy pas encore redémarré : ses entrées et ses suppressions passent
        raw.put("eve", player("old-1", "lobby-1"));
        await(() -> seen.size() == 5);
        raw.delete("eve");
        await(() -> seen.size() == 6);
        // le controller redémarre et publie un moment le proxy sans sa clé : pas de retour aux entrées non signées
        announce(services, name, null);
        Thread.sleep(300);
        relay(lobby, "fake", players + "zoe");
        assertThat(read.get("zoe")).isNull();
        assertThat(seen).containsExactly("steve=" + new String(player(name, "lobby-1"), StandardCharsets.UTF_8),
                "alex=" + new String(player(name, "lobby-1"), StandardCharsets.UTF_8),
                "steve=" + new String(player(name, "lobby-2"), StandardCharsets.UTF_8), "steve=null",
                "eve=" + new String(player("old-1", "lobby-1"), StandardCharsets.UTF_8), "eve=null");
    }

    @Test
    void theControllerTrustsTheSubjectNotTheContentOfAReport() throws Exception {
        for (String name : List.of("lobby-1", "game-1")) {
            client.resource(Serialization.unmarshal("""
                    apiVersion: ksmc.io/v1alpha1
                    kind: CloudService
                    metadata: {name: %s, namespace: prod}
                    spec: {environment: server, software: {name: paper}}
                    """.formatted(name), CloudService.class)).create();
        }
        BridgeHub hub = new BridgeHub(client, "prod", e -> { }, Clock.systemUTC());
        hub.attach(controller);
        controller.connection().flush(Duration.ofSeconds(3));
        NatsMessaging lobby = service("t-lobby");
        lobby.connection().publish(BridgeSubjects.report("prod", "lobby-1"), bytes("{\"service\":\"game-1\",\"onlinePlayers\":99}"));
        lobby.connection().publish(BridgeSubjects.report("prod", "lobby-1"), bytes("{\"service\":\"lobby-1\",\"onlinePlayers\":2}"));
        await(() -> players("lobby-1") != null);
        assertThat(players("lobby-1")).isEqualTo(2);
        assertThat(players("game-1")).isNull();
    }

    Integer players(String service) {
        CloudService s = client.resources(CloudService.class).inNamespace("prod").withName(service).get();
        return s.getStatus() == null ? null : s.getStatus().onlinePlayers;
    }

    @Test
    void theSigningKeyIsCreatedOnceAndReused() {
        String issuer = NatsAuthCallout.signingKey(client, "prod").publicKey;
        assertThat(issuer).matches("A[A-Z2-7]{55}");
        assertThat(NatsAuthCallout.signingKey(client, "prod").publicKey).isEqualTo(issuer);
    }

    @Test
    void onlyServicePodsAreRecognized() {
        for (String name : List.of("lobby-1", "other")) {
            client.resource(new PodBuilder().withNewMetadata().withName(name).withNamespace("prod")
                    .withLabels("other".equals(name) ? Map.of() : Map.of(Ksmc.LABEL_SERVICE, name, Ksmc.LABEL_TASK, "lobby",
                            Ksmc.LABEL_ENVIRONMENT, "server")).endMetadata().build()).create();
        }
        assertThat(InternalApi.servicePod(client, new PodIdentity("prod", "ksmc-service", "lobby-1"), "prod")).isPresent();
        assertThat(InternalApi.servicePod(client, new PodIdentity("prod", "ksmc-service", "other"), "prod")).isEmpty();
        assertThat(InternalApi.servicePod(client, new PodIdentity("prod", "ksmc-builder", "lobby-1"), "prod")).isEmpty();
        assertThat(InternalApi.servicePod(client, new PodIdentity("test", "ksmc-service", "lobby-1"), "prod")).isEmpty();
    }

    @Test
    void anInvalidTokenIsRefusedAndTheServiceRetriesUntilTheControllerAnswers() throws Exception {
        assertThatThrownBy(() -> Nats.connect(new Options.Builder().server(url).token("nope".toCharArray()).build()))
                .isInstanceOf(java.io.IOException.class);
        // controller absent : refus répétés, puis connexion dès son retour
        controller.close();
        var pending = java.util.concurrent.CompletableFuture.supplyAsync(() -> {
            try {
                return service("t-lobby");
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        Thread.sleep(12_000);
        assertThat(pending).isNotDone();
        controller = connectController();
        assertThat(pending.get(20, TimeUnit.SECONDS).isConnected()).isTrue();
    }
}
