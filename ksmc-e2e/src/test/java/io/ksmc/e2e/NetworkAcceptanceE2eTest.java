package io.ksmc.e2e;

import static io.ksmc.e2e.BridgeNetworkingE2eTest.diagnostics;
import static io.ksmc.e2e.BridgeNetworkingE2eTest.logs;
import static io.ksmc.e2e.BridgeNetworkingE2eTest.running;
import static io.ksmc.e2e.BridgeNetworkingE2eTest.task;
import static io.ksmc.e2e.E2eSupport.CLIENT;
import static io.ksmc.e2e.E2eSupport.NAMESPACE;
import static io.ksmc.e2e.E2eSupport.await;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import io.fabric8.kubernetes.client.LocalPortForward;
import io.ksmc.api.model.CloudService;
import io.ksmc.api.model.ServiceTask;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;

/**
 * Recette « réseau complet » (p12) : proxies Velocity et BungeeCord, lobby Paper, task Spigot 1.8.8 (BuildTools),
 * serveurs Fabric et NeoForge ; un joueur bot (protocole 1.8) entre par chaque proxy, atterrit sur le fallback,
 * change de serveur via l'API puis est expulsé.
 */
@Order(Integer.MAX_VALUE - 1)
class NetworkAcceptanceE2eTest {

    static final Duration START = Duration.ofMinutes(20);
    static final List<String> SERVERS = List.of("e2ea-lobby-1", "e2ea-legacy-1", "e2ea-legacy-2", "e2ea-fabric-1",
            "e2ea-neoforge-1");
    static ApiClient api;

    static void server(String name, String software, String version, int memory, int count, String extra) {
        task("""
                apiVersion: ksmc.io/v1
                kind: ServiceTask
                metadata: {name: %s, labels: {e2e: acceptance}}
                spec:
                  environment: server
                  software: {name: %s, version: "%s"}
                  memoryMb: %d
                  minServiceCount: %d
                  bridge: {forwarding: legacy}
                %s
                """.formatted(name, software, version, memory, count, extra.indent(2)));
    }

    static void proxy(String name, String software) {
        task("""
                apiVersion: ksmc.io/v1
                kind: ServiceTask
                metadata: {name: %s, labels: {e2e: acceptance}}
                spec:
                  environment: proxy
                  software: {name: %s, version: latest}
                  memoryMb: 512
                  minServiceCount: 1
                  bridge: {forwarding: legacy}
                  properties: {ksmc.online-mode: "false"}
                  expose: {type: ClusterIP, maxPlayers: 100}
                """.formatted(name, software));
    }

    @BeforeAll
    static void network() {
        api = new ApiClient();
        api.admin();
        proxy("e2ea-velocity", "velocity");
        proxy("e2ea-bungee", "bungeecord");
        server("e2ea-lobby", "paper", "latest", 1024, 1, "fallback: {enabled: true, priority: 10}");
        // Serveur legacy : fallback prioritaire, c'est là qu'arrive le bot (client 1.8).
        server("e2ea-legacy", "spigot", "1.8.8", 768, 2, "fallback: {enabled: true, priority: 100}");
        server("e2ea-fabric", "fabric", "latest", 1024, 1, "");
        server("e2ea-neoforge", "neoforge", "latest", 2048, 1, "");
    }

    @AfterAll
    static void tearDown() throws Exception {
        CLIENT.resources(io.ksmc.api.model.KsmcModule.class).inNamespace(NAMESPACE).withName("permissions").delete();
        CLIENT.resources(io.ksmc.api.model.KsmcModule.class).inNamespace(NAMESPACE).withName("signs").delete();
        CLIENT.resources(io.ksmc.api.model.KsmcModule.class).inNamespace(NAMESPACE).withName("sanctions").delete();
        CLIENT.resources(io.ksmc.api.model.KsmcModule.class).inNamespace(NAMESPACE).withName("queue").delete();
        CLIENT.resources(io.ksmc.api.model.KsmcModule.class).inNamespace(NAMESPACE).withName("tablist").delete();
        CLIENT.resources(io.ksmc.api.model.KsmcModule.class).inNamespace(NAMESPACE).withName("party").delete();
        CLIENT.resources(ServiceTask.class).inNamespace(NAMESPACE).withLabel("e2e", "acceptance").delete();
        await("services de recette supprimés", Duration.ofMinutes(3), () -> CLIENT.pods().inNamespace(NAMESPACE)
                .list().getItems().stream().noneMatch(p -> p.getMetadata().getName().startsWith("e2ea-")));
        api.close();
    }

    static void awaitRunning(String... services) {
        for (String s : services) {
            try {
                await(s + " Running", START, () -> running(s));
            } catch (AssertionError e) {
                throw new AssertionError(e.getMessage() + diagnostics(s), e);
            }
        }
    }

    /** Joueur dans le registre (GET /api/v1/players/{nom}), ou null. */
    static JsonNode player(String name) {
        HttpResponse<String> r = api.call("GET", "/api/v1/players/" + name, api.admin(), null);
        return r.statusCode() == 200 ? ApiClient.json(r) : null;
    }

    static JsonNode permissionsApi(String method, String path) {
        HttpResponse<String> r = api.call(method, "/api/v1/modules/permissions/" + path, api.admin(), null);
        assertThat(r.statusCode()).as(method + " " + path + " : " + r.body()).isLessThan(300);
        return r.statusCode() == 204 ? null : ApiClient.json(r);
    }

    /** Vrai quand la réponse à {@code command} contient {@code expected} (ou ne le contient plus). */
    static boolean answers(BotClient client, String command, String expected, boolean present) {
        try {
            String reply = client.say(command);
            return !reply.isEmpty() && reply.contains(expected) == present;
        } catch (Exception e) {
            throw new AssertionError(client + " : " + command, e);
        }
    }

    /** Droit accordé puis retiré en jeu, sans reconnexion : commande du proxy et commande du serveur (Spigot 1.8.8). */
    static void permissions(BotClient client, String bot, String proxyCommand) {
        String serverCommand = "/tps";
        String denied = "permission"; // refus de Velocity (bridge) comme de BungeeCord
        String tps = "TPS from last";
        assertThat(answers(client, proxyCommand, denied, true)).as(client + " " + proxyCommand).isTrue();
        assertThat(answers(client, serverCommand, tps, false)).as(client + " " + serverCommand).isTrue();

        permissionsApi("POST", "players/" + bot + "/groups/e2e-staff?duration=1h");
        await(bot + " : droit accordé sur le proxy", Duration.ofSeconds(30), () -> answers(client, proxyCommand, denied, false));
        await(bot + " : droit accordé sur le serveur", Duration.ofSeconds(30), () -> answers(client, serverCommand, tps, true));
        assertThat(permissionsApi("GET", "players/" + bot + "/check?permission=bukkit.command.tps").path("source").asText())
                .isEqualTo("groupe e2e-staff");

        permissionsApi("DELETE", "players/" + bot + "/groups/e2e-staff");
        await(bot + " : droit retiré sur le proxy", Duration.ofSeconds(30), () -> answers(client, proxyCommand, denied, true));
        await(bot + " : droit retiré sur le serveur", Duration.ofSeconds(30), () -> answers(client, serverCommand, tps, false));
    }

    /** Panneau posé devant le joueur : il affiche l'autre service de la task, et un clic y envoie le joueur. */
    static void signClick(BotClient client, String bot, String from, String to) throws Exception {
        await(bot + " : position reçue", Duration.ofSeconds(10), () -> client.position() != null);
        int x = (int) Math.floor(client.position()[0]) + 1;
        int y = (int) Math.floor(client.position()[1]) + 1;
        int z = (int) Math.floor(client.position()[2]);
        command(from, "execute " + bot + " ~ ~ ~ setblock " + x + " " + (y - 1) + " " + z + " wool");
        command(from, "execute " + bot + " ~ ~ ~ setblock " + x + " " + y + " " + z + " standing_sign");
        HttpResponse<String> created = api.call("POST", "/api/v1/modules/signs/signs?task=e2ea-legacy&target=e2ea-legacy&world=world&x="
                + x + "&y=" + y + "&z=" + z, api.admin(), null);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
        await(bot + " : panneau de " + to + " sur " + from, Duration.ofSeconds(30), () -> client.sign(x, y, z).contains(to));
        await(bot + " : bloc du panneau vert sur " + from, Duration.ofSeconds(30), () -> {
            command(from, "testforblock " + x + " " + (y - 1) + " " + z + " wool 5");
            return logs(from).contains("Successfully found the block at " + x + "," + (y - 1) + "," + z);
        });
        client.click(x, y, z);
        await(bot + " envoyé sur " + to + " par le panneau", Duration.ofSeconds(30), () -> player(bot) != null
                && to.equals(player(bot).path("server").asText()));
        api.call("DELETE", "/api/v1/modules/signs/signs/" + ApiClient.json(created).path("id").asText(), api.admin(), null);
    }

    static void command(String service, String command) {
        HttpResponse<String> r = api.call("POST", "/api/v1/services/" + service + "/command", api.admin(), Map.of("command", command));
        assertThat(r.statusCode()).as(r.body()).isLessThan(300);
    }

    static void journey(String proxy, String bot) throws Exception {
        try (LocalPortForward fwd = CLIENT.services().inNamespace(NAMESPACE).withName(proxy).portForward(25565);
                BotClient client = BotClient.connect("127.0.0.1", fwd.getLocalPort(), bot)) {
            await(bot + " en jeu via " + proxy, Duration.ofSeconds(60), () -> {
                if (client.disconnectReason() != null) {
                    throw new AssertionError(client + diagnostics(proxy + "-1"));
                }
                return client.playing();
            });
            await(bot + " dans le registre", Duration.ofSeconds(30), () -> player(bot) != null
                    && player(bot).path("server").asText().startsWith("e2ea-legacy-"));
            JsonNode p = player(bot);
            assertThat(p.get("proxy").asText()).isEqualTo(proxy + "-1");
            String from = p.get("server").asText();
            String to = from.equals("e2ea-legacy-1") ? "e2ea-legacy-2" : "e2ea-legacy-1";

            // le bot est sur le lobby prioritaire : chaque nom de la commande répond, sans le déplacer
            for (String hub : new String[] {"/hub", "/lobby", "/l"}) {
                assertThat(client.say(hub)).as(client + " " + hub).contains("déjà sur un lobby");
            }

            // commande du bridge sur Velocity, commande native réservée aux administrateurs sur BungeeCord (sans message : sans effet)
            permissions(client, bot, proxy.endsWith("velocity") ? "/ksmc glist" : "/alert");

            signClick(client, bot, from, to);
            tablist(client, proxy, bot, to);
            npc(client, bot, to, from);
            mute(client, proxy, bot);
            assertThat(client.playing()).as(client.toString()).isTrue();

            HttpResponse<String> kick = api.call("POST", "/api/v1/players/" + bot + "/kick", api.admin(),
                    Map.of("reason", "recette-ok"));
            assertThat(kick.statusCode()).as(kick.body()).isLessThan(300);
            await(bot + " expulsé", Duration.ofSeconds(30), () -> client.disconnectReason() != null);
            assertThat(client.disconnectReason()).contains("recette-ok");
            await(bot + " sorti du registre", Duration.ofSeconds(30), () -> player(bot) == null);
        }
        ban(proxy, bot);
    }

    static java.util.function.BooleanSupplier attempt(java.util.concurrent.Callable<Boolean> action) {
        return () -> {
            try {
                return action.call();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        };
    }

    /** Textes de la liste sur les deux proxies ; préfixe du groupe ajouté puis retiré sur Velocity seulement. */
    static void tablist(BotClient client, String proxy, String bot, String server) {
        await(bot + " : textes de la liste, reçu " + client.tabText(), Duration.ofSeconds(20),
                () -> client.tabText().contains("recette " + bot) && client.tabText().contains(server));
        await(bot + " : tableau des scores, reçu " + client.sidebar(), Duration.ofSeconds(20),
                () -> client.sidebar().stream().anyMatch(l -> l.replaceAll("§.", "").equals("sur " + server)));
        if (!proxy.endsWith("velocity")) {
            return;
        }
        permissionsApi("POST", "players/" + bot + "/groups/e2e-staff?duration=1h");
        await(bot + " : préfixe dans la liste", Duration.ofSeconds(30), () -> client.tabNames().stream().anyMatch(n -> n.contains("[E2E]")));
        permissionsApi("DELETE", "players/" + bot + "/groups/e2e-staff");
        await(bot + " : préfixe retiré", Duration.ofSeconds(30), () -> client.tabNames().stream().noneMatch(n -> n.contains("[E2E]")));
    }

    /** PNJ placé devant le joueur : un clic l'envoie sur l'autre service de la task. */
    static void npc(BotClient client, String bot, String from, String to) throws Exception {
        await(bot + " : position reçue", Duration.ofSeconds(10), () -> client.position() != null);
        HttpResponse<String> created = api.call("POST", "/api/v1/modules/signs/npcs?task=e2ea-legacy&target=e2ea-legacy&world=world&x="
                + client.position()[0] + "&y=" + client.position()[1] + "&z=" + (client.position()[2] + 1), api.admin(), null);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
        await(bot + " : PNJ visible sur " + from, Duration.ofSeconds(30), () -> !client.armorStands().isEmpty());
        client.use(client.armorStands().iterator().next());
        await(bot + " envoyé sur " + to + " par le PNJ", Duration.ofSeconds(30), () -> on(bot, to));
        api.call("DELETE", "/api/v1/modules/signs/npcs/" + ApiClient.json(created).path("id").asText(), api.admin(), null);
    }

    /** Villageois sur un Paper récent : présent une seule fois, retiré avec le PNJ. */
    static void modernNpc() {
        String service = "e2ea-lobby-1";
        command(service, "forceload add 0 0");
        HttpResponse<String> created = api.call("POST", "/api/v1/modules/signs/npcs?task=e2ea-lobby&target=e2ea-legacy&world=world&x=0.5"
                + "&y=200&z=0.5", api.admin(), null);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
        String count = "execute if entity @e[type=villager,x=0,y=199,z=0,dx=1,dy=2,dz=1]";
        await("villageois sur " + service, Duration.ofSeconds(40), () -> {
            command(service, count);
            return logs(service).contains("Test passed. Count: 1");
        });
        assertThat(logs(service)).doesNotContain("Test passed. Count: 2");
        api.call("DELETE", "/api/v1/modules/signs/npcs/" + ApiClient.json(created).path("id").asText(), api.admin(), null);
        await("villageois retiré", Duration.ofSeconds(30), () -> {
            command(service, count);
            String log = logs(service);
            return log.lastIndexOf("Test failed") > log.lastIndexOf("Test passed");
        });

        created = api.call("POST", "/api/v1/modules/signs/npcs?task=e2ea-lobby&target=e2ea-legacy&world=world&x=0.5&y=200&z=0.5"
                + "&type=mannequin&skin=Notch", api.admin(), null);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
        await("mannequin avec son skin sur " + service, Duration.ofSeconds(40), () -> {
            command(service, "data get entity @e[type=mannequin,limit=1] profile");
            return logs(service).lines().anyMatch(l -> l.contains("has the following entity data") && l.contains("Notch"));
        });
        api.call("DELETE", "/api/v1/modules/signs/npcs/" + ApiClient.json(created).path("id").asText(), api.admin(), null);
    }

    /** Commandes tapées dans la console du proxy : elles passent par une demande prouvée au module. */
    static void mute(BotClient client, String proxy, String bot) throws Exception {
        command(proxy + "-1", "mute " + bot + " 1h recette-mute");
        String[] seen = {""};
        await(bot + " mute", Duration.ofSeconds(30), attempt(() -> (seen[0] = client.say("bonjour")).contains("recette-mute")));
        assertThat(seen[0]).as("message retenu").doesNotContain("bonjour");
        assertThat(client.say("/me danse")).contains("recette-mute");
        command(proxy + "-1", "unmute " + bot);
        try {
            await(bot + " peut écrire", Duration.ofSeconds(30), attempt(() -> (seen[0] = client.say("bonjour")).contains("bonjour")));
        } catch (AssertionError e) {
            throw new AssertionError(e.getMessage() + ", reçu : " + seen[0], e);
        }
    }

    /** Joueur banni en ligne : expulsé, refusé au retour, admis une fois le bannissement levé. */
    static void ban(String proxy, String bot) throws Exception {
        try (LocalPortForward fwd = CLIENT.services().inNamespace(NAMESPACE).withName(proxy).portForward(25565)) {
            try (BotClient client = BotClient.connect("127.0.0.1", fwd.getLocalPort(), bot)) {
                await(bot + " revenu", Duration.ofSeconds(60), () -> client.playing() && player(bot) != null);
                command(proxy + "-1", "ban " + bot + " 1h recette-ban");
                await(bot + " banni", Duration.ofSeconds(30), () -> client.disconnectReason() != null);
                assertThat(client.disconnectReason()).contains("recette-ban");
            }
            try (BotClient client = BotClient.connect("127.0.0.1", fwd.getLocalPort(), bot)) {
                await(bot + " refusé", Duration.ofSeconds(30), () -> client.disconnectReason() != null);
                assertThat(client.disconnectReason()).contains("recette-ban");
                assertThat(client.playing()).isFalse();
            }
            command(proxy + "-1", "unban " + bot);
            await("bannissement levé", Duration.ofSeconds(30), () -> ApiClient.json(api.call("GET",
                    "/api/v1/modules/sanctions/sanctions?active=true", api.admin(), null)).isEmpty());
            await(bot + " de nouveau admis", Duration.ofSeconds(60), attempt(() -> {
                try (BotClient client = BotClient.connect("127.0.0.1", fwd.getLocalPort(), bot)) {
                    for (int i = 0; i < 50 && client.disconnectReason() == null && !client.playing(); i++) {
                        Thread.sleep(100);
                    }
                    return client.playing();
                }
            }));
        }
    }

    @Test
    void fullNetworkWithBotPlayer() throws Exception {
        awaitRunning("e2ea-velocity-1", "e2ea-bungee-1");
        awaitRunning(SERVERS.toArray(String[]::new));

        // Chaque proxy connaît tous les serveurs de jeu.
        for (String proxy : List.of("e2ea-velocity-1", "e2ea-bungee-1")) {
            for (String server : SERVERS) {
                await(server + " enregistré dans " + proxy, Duration.ofSeconds(60),
                        () -> logs(proxy).contains("serveur ajouté : " + server));
            }
        }
        // Les bridges des serveurs moddés remontent leur état (registre des services).
        for (String modded : List.of("e2ea-fabric-1", "e2ea-neoforge-1")) {
            await("rapport du bridge de " + modded, Duration.ofSeconds(60), () -> {
                CloudService svc = CLIENT.resources(CloudService.class).inNamespace(NAMESPACE).withName(modded).get();
                return svc.getStatus().maxPlayers != null && svc.getStatus().maxPlayers > 0;
            });
        }

        assertThat(logs("e2ea-lobby-1")).contains("permissions du réseau prises en charge");
        for (String module : List.of("permissions", "signs", "sanctions", "queue")) {
            task("""
                    apiVersion: ksmc.io/v1
                    kind: KsmcModule
                    metadata: {name: %s}
                    spec: {source: {builtin: %s}%s}
                    """.formatted(module, module, module.equals("signs") ? ", config: {blocks: {online: lime}}" : ""));
        }
        await("modules actifs", Duration.ofMinutes(1), () -> api.call("GET", "/api/v1/modules/permissions/groups",
                api.admin(), null).statusCode() == 200
                && api.call("GET", "/api/v1/modules/signs/signs", api.admin(), null).statusCode() == 200
                && api.call("GET", "/api/v1/modules/sanctions/sanctions", api.admin(), null).statusCode() == 200
                && api.call("GET", "/api/v1/modules/queue/queues", api.admin(), null).statusCode() == 200);
        task("""
                apiVersion: ksmc.io/v1
                kind: KsmcModule
                metadata: {name: tablist}
                spec:
                  source: {builtin: tablist}
                  config: {header: ["&arecette {player}"], footer: ["{server}"], refreshSeconds: 1,
                           otherServersFormat: "{player} sur {server}", sidebar: ["", "&asur {server}"]}
                """);
        task("""
                apiVersion: ksmc.io/v1
                kind: KsmcModule
                metadata: {name: party}
                spec: {source: {builtin: party}, config: {followToLobby: true}}
                """);
        permissionsApi("PUT", "groups/e2e-staff?priority=10&prefix=%5BE2E%5D");
        permissionsApi("POST", "groups/e2e-staff/permissions?permission=ksmc.command.*");
        permissionsApi("POST", "groups/e2e-staff/permissions?permission=bungeecord.command.*");
        permissionsApi("POST", "groups/e2e-staff/permissions?permission=bukkit.command.*");

        modernNpc();
        journey("e2ea-velocity", "BotVelocity");
        journey("e2ea-bungee", "BotBungee");
        queue();
    }

    /** Serveur à une place : le second joueur, sur un autre proxy, attend au lobby puis prend la place libérée. */
    static void queue() throws Exception {
        // les serveurs moddés ont fini : leur mémoire sert au serveur plein
        for (String done : List.of("e2ea-fabric", "e2ea-neoforge")) {
            CLIENT.resources(ServiceTask.class).inNamespace(NAMESPACE).withName(done).delete();
        }
        server("e2ea-tiny", "spigot", "1.8.8", 768, 1, "processArgs: [--max-players, \"1\"]");
        awaitRunning("e2ea-tiny-1");
        try (LocalPortForward velocity = CLIENT.services().inNamespace(NAMESPACE).withName("e2ea-velocity").portForward(25565);
                LocalPortForward bungee = CLIENT.services().inNamespace(NAMESPACE).withName("e2ea-bungee").portForward(25565);
                BotClient first = BotClient.connect("127.0.0.1", velocity.getLocalPort(), "BotFirst");
                BotClient second = BotClient.connect("127.0.0.1", bungee.getLocalPort(), "BotSecond")) {
            for (String bot : List.of("BotFirst", "BotSecond")) {
                await(bot + " au lobby", Duration.ofSeconds(60), () -> on(bot, "e2ea-legacy-"));
            }
            reports(first, second);
            party(first, second);
            sendToTiny("BotFirst");
            await("BotFirst sur le serveur à une place", Duration.ofSeconds(30), () -> on("BotFirst", "e2ea-tiny-1"));
            await("serveur plein", Duration.ofSeconds(30), () -> "1/1".equals(CLIENT.resources(CloudService.class)
                    .inNamespace(NAMESPACE).withName("e2ea-tiny-1").get().getStatus().players));
            sendToTiny("BotSecond");
            await("BotSecond en file", Duration.ofSeconds(30), () -> {
                JsonNode queue = ApiClient.json(api.call("GET", "/api/v1/modules/queue/queues", api.admin(), null));
                return queue.size() == 1 && queue.get(0).path("player").asText().equals("BotSecond");
            });
            // l'autre joueur est sur un autre serveur et un autre proxy
            await("BotSecond dans la liste de BotFirst", Duration.ofSeconds(30),
                    () -> first.tabNames().stream().anyMatch(n -> n.contains("BotSecond sur e2ea-legacy-")));
            assertThat(second.say("/queue")).contains("1").contains("e2ea-tiny");
            assertThat(on("BotSecond", "e2ea-legacy-")).as("attend au lobby").isTrue();
            first.close();
            await("BotSecond envoyé à la place libérée", Duration.ofSeconds(60), () -> on("BotSecond", "e2ea-tiny-1"));
            assertThat(second.disconnectReason()).isNull();
        }
    }

    /** Signalement fait sur un proxy, vu par l'équipe sur l'autre, puis avertissement reçu par le joueur signalé. */
    static void reports(BotClient staff, BotClient player) throws Exception {
        permissionsApi("POST", "groups/e2e-staff/permissions?permission=ksmc.reports.notify");
        permissionsApi("POST", "players/BotFirst/groups/e2e-staff?duration=1h");
        await("BotFirst dans l'équipe", Duration.ofSeconds(30), attempt(() -> staff.say("/reports").contains("Aucun signalement")));
        assertThat(player.say("/report BotVelocity recette-triche")).contains("transmis");
        await("signalement annoncé à l'équipe", Duration.ofSeconds(20), () -> staff.heard("recette-triche"));
        JsonNode open = ApiClient.json(api.call("GET", "/api/v1/modules/sanctions/reports", api.admin(), null));
        assertThat(open.at("/0/reporter").asText()).isEqualTo("BotSecond");
        assertThat(staff.say("/reports close " + open.at("/0/id").asText())).contains("trait");
        staff.say("/warn BotSecond recette-avertissement");
        await("avertissement reçu", Duration.ofSeconds(20), () -> player.heard("recette-avertissement"));
        permissionsApi("DELETE", "players/BotFirst/groups/e2e-staff");
    }

    /** Groupe formé entre deux proxies : le membre suit le chef d'un serveur à l'autre. */
    static void party(BotClient leader, BotClient member) throws Exception {
        await("commande /party active", Duration.ofSeconds(30), attempt(() -> leader.say("/party list").contains("aucun groupe")));
        assertThat(leader.say("/party invite BotSecond")).contains("Invitation envoy");
        await("groupe formé", Duration.ofSeconds(20), attempt(() -> {
            member.say("/party accept BotFirst");
            return member.say("/party list").contains("BotFirst");
        }));
        String to = player("BotFirst").path("server").asText().equals("e2ea-legacy-1") ? "e2ea-legacy-2" : "e2ea-legacy-1";
        send("BotFirst", to);
        await("BotSecond suit BotFirst sur " + to, Duration.ofSeconds(40), () -> on("BotFirst", to) && on("BotSecond", to));
        leader.say("/party leave");
        await("groupe dissous", Duration.ofSeconds(20), () -> ApiClient.json(api.call("GET", "/api/v1/modules/party/parties", api.admin(),
                null)).isEmpty());
    }

    static boolean on(String bot, String server) {
        JsonNode p = player(bot);
        return p != null && p.path("server").asText().startsWith(server);
    }

    static void sendToTiny(String bot) {
        send(bot, "e2ea-tiny-1");
    }

    static void send(String bot, String service) {
        HttpResponse<String> r = api.call("POST", "/api/v1/players/" + bot + "/send", api.admin(), Map.of("service", service));
        assertThat(r.statusCode()).as(r.body()).isLessThan(300);
    }
}
