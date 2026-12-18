package io.ksmc.e2e;

import static io.ksmc.e2e.BridgeNetworkingE2eTest.logs;
import static io.ksmc.e2e.BridgeNetworkingE2eTest.running;
import static io.ksmc.e2e.BridgeNetworkingE2eTest.secret;
import static io.ksmc.e2e.BridgeNetworkingE2eTest.task;
import static io.ksmc.e2e.E2eSupport.CLIENT;
import static io.ksmc.e2e.E2eSupport.NAMESPACE;
import static io.ksmc.e2e.E2eSupport.await;
import static org.assertj.core.api.Assertions.assertThat;

import io.fabric8.kubernetes.client.LocalPortForward;
import io.ksmc.api.model.ServiceTask;
import io.ksmc.messaging.nats.NatsMessaging;
import io.ksmc.wire.Wire;
import io.ksmc.wire.bridge.BridgeSubjects;
import io.ksmc.wire.bridge.PlayerInfo;
import io.ksmc.wire.messaging.SignedValue;
import io.ksmc.wire.messaging.Identity;
import java.nio.charset.StandardCharsets;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Scénarios du change p13 : réseau à plusieurs proxies Velocity. */
@org.junit.jupiter.api.TestMethodOrder(org.junit.jupiter.api.MethodOrderer.OrderAnnotation.class)
class MultiProxyE2eTest {
    static final Duration TIMEOUT = Duration.ofMinutes(8);
    static final Duration START = Duration.ofMinutes(20);
    static LocalPortForward natsForward;
    static NatsMessaging controller;

    @BeforeAll
    static void network() throws Exception {
        natsForward = CLIENT.services().inNamespace(NAMESPACE).withName("ksmc-nats").portForward(4222);
        controller = NatsMessaging.connect(Identity.controller(NAMESPACE), "nats://127.0.0.1:" + natsForward.getLocalPort(),
                "controller", secret("controller-password"));
        // Les proxies ignorent une entrée de joueur non signée : signer comme le controller.
        var signing = CLIENT.secrets().inNamespace(NAMESPACE).withName("ksmc-signing-key").require().getData();
        controller.withSigning(java.security.KeyFactory.getInstance("EC").generatePrivate(
                new java.security.spec.PKCS8EncodedKeySpec(decodeTwice(signing.get("key")))),
                SignedValue.publicKey(new String(java.util.Base64.getDecoder().decode(signing.get("public")), StandardCharsets.UTF_8)));
        task("""
                apiVersion: ksmc.io/v1
                kind: ServiceTask
                metadata: {name: e2em-proxy, labels: {e2e: multiproxy}}
                spec:
                  environment: proxy
                  software: {name: velocity, version: latest}
                  memoryMb: 512
                  minServiceCount: 2
                  bridge: {forwarding: legacy}
                  properties: {ksmc.online-mode: "false", ksmc.transfer.fallback-message: "e2e-reconnecte-toi"}
                  expose: {type: ClusterIP}
                """);
        // Lobby 1.8.8 (BuildTools, en cache pour la recette réseau) : le bot parle le protocole 1.8.
        task("""
                apiVersion: ksmc.io/v1
                kind: ServiceTask
                metadata: {name: e2em-lobby, labels: {e2e: multiproxy}}
                spec:
                  environment: server
                  software: {name: spigot, version: "1.8.8"}
                  memoryMb: 768
                  minServiceCount: 1
                  bridge: {forwarding: legacy}
                  fallback: {enabled: true, priority: 10}
                """);
        await("deux proxies Running", TIMEOUT, () -> running("e2em-proxy-1") && running("e2em-proxy-2"));
        await("lobby Running", START, () -> running("e2em-lobby-1"));
        await("bridges connectés", Duration.ofSeconds(60), () -> logs("e2em-proxy-1").contains("connecté au cloud")
                && logs("e2em-proxy-2").contains("connecté au cloud"));
    }

    @AfterAll
    static void tearDown() throws Exception {
        CLIENT.resources(ServiceTask.class).inNamespace(NAMESPACE).withLabel("e2e", "multiproxy").delete();
        await("proxies supprimés", Duration.ofMinutes(3), () -> CLIENT.pods().inNamespace(NAMESPACE).list().getItems()
                .stream().noneMatch(p -> p.getMetadata().getName().startsWith("e2em-")));
        controller.close();
        natsForward.close();
    }

    /** La clé est en base64 dans la donnée, elle-même en base64, du Secret. */
    static byte[] decodeTwice(String data) {
        return java.util.Base64.getDecoder().decode(java.util.Base64.getDecoder().decode(data));
    }

    /** UUID d'un joueur hors ligne (identique sur tous les proxies). */
    static String offlineUuid(String name) {
        return UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(StandardCharsets.UTF_8)).toString();
    }

    /** Raison de déconnexion du bot {@code name} entré par le Pod {@code pod}, ou {@code "en jeu"}. */
    static String joinVia(String pod, String name) throws Exception {
        try (LocalPortForward fwd = CLIENT.pods().inNamespace(NAMESPACE).withName(pod).portForward(25565);
                BotClient bot = BotClient.connect("127.0.0.1", fwd.getLocalPort(), name)) {
            await(name + " via " + pod, Duration.ofSeconds(60), () -> bot.disconnectReason() != null || bot.playing());
            return bot.playing() ? "en jeu" : bot.disconnectReason();
        }
    }

    static void hold(String name, String proxy, String server) {
        PlayerInfo p = new PlayerInfo();
        p.uuid = offlineUuid(name);
        p.name = name;
        p.proxy = proxy;
        p.server = server;
        p.connectedAt = System.currentTimeMillis();
        controller.keyValue(BridgeSubjects.PLAYERS_BUCKET).put(p.uuid, Wire.toJson(p).getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void glistOnOneProxyCountsPlayersOfAllProxies() throws Exception {
        // Les sessions du bucket expirent au bout de 30 s (PLAYERS_TTL) : chaque essai les réécrit puis renvoie la
        // commande, pour ne pas dépendre du délai de livraison d'une commande unique.
        boolean answered = false;
        for (int attempt = 1; attempt <= 3 && !answered; attempt++) {
            hold("Carol", "e2em-proxy-1", "e2em-lobby-1");
            hold("Dave", "e2em-proxy-2", "e2em-lobby-1");
            try (ApiClient api = new ApiClient()) {
                HttpResponse<String> r = api.call("POST", "/api/v1/services/e2em-proxy-1/command", api.admin(),
                        Map.of("command", "glist"));
                assertThat(r.statusCode()).as(r.body()).isLessThan(300);
            }
            long deadline = System.currentTimeMillis() + 20_000;
            while (!(answered = logs("e2em-proxy-1").contains("2 joueur(s) en ligne sur le réseau"))
                    && System.currentTimeMillis() < deadline) {
                Thread.sleep(2000);
            }
        }
        if (!answered) {
            String log = logs("e2em-proxy-1");
            throw new AssertionError("timeout: réponse de /glist ; fin du log de e2em-proxy-1 :\n"
                    + log.substring(Math.max(0, log.length() - 4000)));
        }
        assertThat(logs("e2em-proxy-1")).contains("e2em-lobby-1 (2) : Carol, Dave");
        controller.keyValue(BridgeSubjects.PLAYERS_BUCKET).delete(offlineUuid("Carol"));
        controller.keyValue(BridgeSubjects.PLAYERS_BUCKET).delete(offlineUuid("Dave"));
    }

    @Test
    void secondSessionOfAPlayerIsRefused() throws Exception {
        // Session de Bob tenue par e2em-proxy-1 (telle que l'écrit son bridge à la connexion).
        PlayerInfo held = new PlayerInfo();
        held.uuid = offlineUuid("Bob");
        held.name = "Bob";
        held.proxy = "e2em-proxy-1";
        held.connectedAt = System.currentTimeMillis();
        controller.keyValue(BridgeSubjects.PLAYERS_BUCKET).put(held.uuid, Wire.toJson(held).getBytes(StandardCharsets.UTF_8));

        assertThat(joinVia("e2em-proxy-2", "Bob")).contains("déjà connecté");
        // Même pseudo à la casse près (mode hors ligne : autre UUID) : refusé aussi.
        Thread.sleep(4000);
        assertThat(joinVia("e2em-proxy-2", "bob")).contains("déjà connecté");

        // Session libérée : Bob entre (après le délai anti-flood de Velocity, 3 s par IP).
        controller.keyValue(BridgeSubjects.PLAYERS_BUCKET).delete(held.uuid);
        Thread.sleep(4000);
        assertThat(joinVia("e2em-proxy-2", "Bob")).isEqualTo("en jeu");
    }

    static void proxyTask(String name, String extra) {
        task("""
                apiVersion: ksmc.io/v1
                kind: ServiceTask
                metadata: {name: %s, labels: {e2e: multiproxy}}
                spec:
                  environment: proxy
                  software: {name: velocity, version: latest}
                  memoryMb: 512
                  minServiceCount: 1
                  bridge: {forwarding: legacy}
                  expose: {type: NodePort, maxPlayers: 50}
                %s
                """.formatted(name, extra.indent(2)));
    }

    static int pingOnline(String service) {
        try (LocalPortForward fwd = CLIENT.services().inNamespace(NAMESPACE).withName(service).portForward(25565)) {
            return com.google.gson.JsonParser.parseString(ServerListPing.ping("127.0.0.1", fwd.getLocalPort()))
                    .getAsJsonObject().getAsJsonObject("players").get("online").getAsInt();
        } catch (java.io.IOException e) {
            return -1;
        }
    }

    @Test
    @org.junit.jupiter.api.Order(10)
    void proxyTasksHaveIndependentSettingsAndShareServers() throws Exception {
        proxyTask("e2em-eu", "maintenance: true\nproperties: {ksmc.online-mode: \"false\", ksmc.maintenance.message: e2e-maintenance}");
        proxyTask("e2em-us", "properties: {ksmc.online-mode: \"false\", ksmc.player-count.scope: task}");
        await("proxies eu et us Running", TIMEOUT, () -> running("e2em-eu-1") && running("e2em-us-1"));
        await("lobby partagé enregistré", Duration.ofSeconds(60), () -> logs("e2em-us-1").contains("serveur ajouté : e2em-lobby-1")
                && logs("e2em-eu-1").contains("serveur ajouté : e2em-lobby-1"));

        // Une exposition par task, qui ne mène qu'à ses proxies.
        for (String t : new String[] {"e2em-eu", "e2em-us"}) {
            io.fabric8.kubernetes.api.model.Service svc = CLIENT.services().inNamespace(NAMESPACE).withName(t).get();
            assertThat(svc.getSpec().getType()).isEqualTo("NodePort");
            assertThat(svc.getSpec().getSelector()).containsEntry("ksmc.io/task", t);
        }

        // Maintenance de eu seulement.
        try (LocalPortForward eu = CLIENT.services().inNamespace(NAMESPACE).withName("e2em-eu").portForward(25565);
                BotClient refused = BotClient.connect("127.0.0.1", eu.getLocalPort(), "Frank")) {
            await("Frank refusé par eu", Duration.ofSeconds(60), () -> refused.disconnectReason() != null);
            assertThat(refused.disconnectReason()).contains("e2e-maintenance");
        }
        try (LocalPortForward us = CLIENT.services().inNamespace(NAMESPACE).withName("e2em-us").portForward(25565);
                BotClient grace = BotClient.connect("127.0.0.1", us.getLocalPort(), "Grace")) {
            await("Grace en jeu via us", Duration.ofSeconds(60), () -> {
                if (grace.disconnectReason() != null) {
                    throw new AssertionError(grace + BridgeNetworkingE2eTest.diagnostics("e2em-us-1"));
                }
                return grace.playing();
            });
            // Compteur limité à la task : us voit Grace (1 joueur) quels que soient les autres proxies.
            await("ping de us à 1 joueur", Duration.ofSeconds(30), () -> pingOnline("e2em-us") == 1);
            // Les sessions bloquent aussi entre tasks : Grace ne peut pas entrer en plus via e2em-proxy-1.
            assertThat(joinVia("e2em-proxy-1", "Grace")).contains("déjà connecté");
        }
        CLIENT.resources(ServiceTask.class).inNamespace(NAMESPACE).withName("e2em-eu").delete();
        CLIENT.resources(ServiceTask.class).inNamespace(NAMESPACE).withName("e2em-us").delete();
    }

    /** Dernier scénario : arrête e2em-proxy-2 (remplacé ensuite par la task). */
    @Test
    @org.junit.jupiter.api.Order(Integer.MAX_VALUE)
    void stoppingProxyDisconnectsOldClientsWithFallbackMessage() throws Exception {
        Thread.sleep(4000); // délai anti-flood de Velocity (3 s par IP) après les connexions précédentes
        try (LocalPortForward fwd = CLIENT.pods().inNamespace(NAMESPACE).withName("e2em-proxy-2").portForward(25565);
                BotClient bot = BotClient.connect("127.0.0.1", fwd.getLocalPort(), "Eve")) {
            await("Eve en jeu via e2em-proxy-2", Duration.ofSeconds(60), () -> {
                if (bot.disconnectReason() != null) {
                    throw new AssertionError(bot + BridgeNetworkingE2eTest.diagnostics("e2em-proxy-2"));
                }
                return bot.playing();
            });
            CLIENT.resources(io.ksmc.api.model.CloudService.class).inNamespace(NAMESPACE).withName("e2em-proxy-2").delete();
            await("Eve déconnectée", Duration.ofSeconds(60), () -> bot.disconnectReason() != null);
            assertThat(bot.disconnectReason()).contains("e2e-reconnecte-toi");
        }
    }

    /** Répartiteur Ksmc : deux joueurs connectés en même temps arrivent sur deux proxies différents. */
    @Test
    @org.junit.jupiter.api.Order(Integer.MAX_VALUE)
    void gatewaySpreadsPlayersOverTheProxies() throws Exception {
        task("""
                apiVersion: ksmc.io/v1
                kind: ServiceTask
                metadata: {name: e2em-gw, labels: {e2e: multiproxy}}
                spec:
                  environment: proxy
                  software: {name: velocity, version: latest}
                  memoryMb: 512
                  minServiceCount: 2
                  bridge: {forwarding: legacy}
                  properties: {ksmc.online-mode: "false"}
                  expose: {type: ClusterIP, gateway: {replicas: 1}}
                """);
        await("proxies du répartiteur Running", TIMEOUT, () -> running("e2em-gw-1") && running("e2em-gw-2"));
        await("répartiteur prêt", Duration.ofMinutes(3), () -> {
            var d = CLIENT.apps().deployments().inNamespace(NAMESPACE).withName("e2em-gw-gateway").get();
            return d != null && d.getStatus() != null && Integer.valueOf(1).equals(d.getStatus().getReadyReplicas());
        });
        try (LocalPortForward a = CLIENT.services().inNamespace(NAMESPACE).withName("e2em-gw").portForward(25565);
                BotClient ivy = BotClient.connect("127.0.0.1", a.getLocalPort(), "Ivy")) {
            await("Ivy en jeu", Duration.ofSeconds(90), () -> ivy.playing() || ivy.disconnectReason() != null);
            assertThat(ivy.disconnectReason()).isNull();
            try (BotClient jack = BotClient.connect("127.0.0.1", a.getLocalPort(), "Jack")) {
                await("Jack en jeu", Duration.ofSeconds(90), () -> jack.playing() || jack.disconnectReason() != null);
                assertThat(jack.disconnectReason()).isNull();
                String one = logs("e2em-gw-1");
                String two = logs("e2em-gw-2");
                assertThat((one.contains("Ivy") && two.contains("Jack")) || (one.contains("Jack") && two.contains("Ivy")))
                        .as("un joueur par proxy").isTrue();
            }
        }

        // Répartiteur sur le port du nœud : le joueur arrive avec sa vraie adresse (celle du runner sur le réseau de kind).
        String node = CLIENT.nodes().list().getItems().get(0).getStatus().getAddresses().stream()
                .filter(x -> "InternalIP".equals(x.getType())).findFirst().orElseThrow().getAddress();
        gatewayPatch("{\"replicas\": 1, \"hostPort\": 25599}");
        await("répartiteur sur le port du nœud", Duration.ofMinutes(3), () -> gatewayReady(true)
                && Integer.valueOf(25599).equals(CLIENT.apps().deployments().inNamespace(NAMESPACE).withName("e2em-gw-gateway").get()
                        .getSpec().getTemplate().getSpec().getContainers().get(0).getPorts().get(0).getHostPort()));
        try (BotClient kim = BotClient.connect(node, 25599, "Kim")) {
            await("Kim en jeu", Duration.ofSeconds(90), () -> kim.playing() || kim.disconnectReason() != null);
            assertThat(kim.disconnectReason()).isNull();
            String seen = logs("e2em-gw-1") + logs("e2em-gw-2");
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("Kim \\(/([0-9.]+):").matcher(seen);
            assertThat(m.find()).as("adresse de Kim dans les proxies").isTrue();
            assertThat(m.group(1)).as("adresse réelle, pas celle d'un Pod").doesNotStartWith("10.244.").isNotEqualTo("127.0.0.1");
        }

        // Anti-DDoS dont la liste ne contient pas le joueur : sa connexion est fermée par le répartiteur.
        gatewayPatch("{\"replicas\": 1, \"hostPort\": 25599, \"shield\": {\"cidrs\": [\"192.0.2.0/24\"]}}");
        await("répartiteur avec anti-DDoS", Duration.ofMinutes(3), () -> gatewayReady(true)
                && CLIENT.apps().deployments().inNamespace(NAMESPACE).withName("e2em-gw-gateway").get().getSpec().getTemplate()
                        .getSpec().getContainers().get(0).getEnv().stream().anyMatch(e -> e.getName().equals("KSMC_GATEWAY_SHIELD_CIDRS")));
        try (BotClient lou = BotClient.connect(node, 25599, "Lou")) {
            await("Lou refusé", Duration.ofSeconds(60), () -> lou.playing() || lou.disconnectReason() != null);
            assertThat(lou.playing()).isFalse();
        }
        await("refus dans le journal du répartiteur", Duration.ofSeconds(30), () -> CLIENT.apps().deployments().inNamespace(NAMESPACE)
                .withName("e2em-gw-gateway").getLog().contains("Anti-DDoS : connexion de"));
        CLIENT.resources(ServiceTask.class).inNamespace(NAMESPACE).withName("e2em-gw").delete();
    }

    private static void gatewayPatch(String gateway) {
        CLIENT.resources(ServiceTask.class).inNamespace(NAMESPACE).withName("e2em-gw").patch(
                io.fabric8.kubernetes.client.dsl.base.PatchContext.of(io.fabric8.kubernetes.client.dsl.base.PatchType.JSON_MERGE),
                "{\"spec\": {\"expose\": {\"gateway\": " + gateway + "}}}");
    }

    /** Répartiteur prêt et entièrement remplacé (aucun ancien Pod) ; {@code strict} : la nouvelle génération observée. */
    private static boolean gatewayReady(boolean strict) {
        var d = CLIENT.apps().deployments().inNamespace(NAMESPACE).withName("e2em-gw-gateway").get();
        if (d == null || d.getStatus() == null) {
            return false;
        }
        var st = d.getStatus();
        boolean observed = !strict || java.util.Objects.equals(st.getObservedGeneration(), d.getMetadata().getGeneration());
        return observed && Integer.valueOf(1).equals(st.getReadyReplicas()) && Integer.valueOf(1).equals(st.getUpdatedReplicas())
                && Integer.valueOf(1).equals(st.getReplicas());
    }
}
