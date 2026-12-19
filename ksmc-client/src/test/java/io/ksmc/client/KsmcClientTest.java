package io.ksmc.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class KsmcClientTest {
    private FakeController api;

    @BeforeEach
    void start() throws Exception {
        api = new FakeController();
    }

    @AfterEach
    void stop() {
        api.close();
    }

    /** Les deux transports : HttpURLConnection (Java 8 à 10) et java.net.http (Java 11+). */
    static Stream<String> transports() {
        return Stream.of("urlconnection", "jdk");
    }

    private KsmcClient client(String transport, String token) {
        Transport t = transport.equals("jdk") ? new JdkHttpTransport(5000) : new UrlConnectionTransport(5000);
        return KsmcClient.builder(api.url() + "/").token(token).transport(t).build();
    }

    @Test
    void defaultTransportIsJavaNetHttpFromJava11() {
        KsmcClient c = KsmcClient.builder("http://localhost:8080").build();
        assertThat(c.transport()).isInstanceOf(JdkHttpTransport.class);
        assertThat(c.baseUrl()).isEqualTo("http://localhost:8080");
    }

    @ParameterizedTest
    @MethodSource("transports")
    void sendsTokenAndCommand(String transport) {
        api.json("POST /api/v1/services/lobby-1/command", 202, "{\"service\":\"lobby-1\",\"command\":\"say salut\"}");
        JsonObject r = client(transport, "ksmc_abc").services().command("lobby-1", "say salut");

        assertThat(r.get("command").getAsString()).isEqualTo("say salut");
        FakeController.Request req = api.requests.get(0);
        assertThat(req.header("Authorization")).isEqualTo("Bearer ksmc_abc");
        assertThat(req.header("Content-Type")).startsWith("application/json");
        assertThat(JsonParser.parseString(req.text()).getAsJsonObject().get("command").getAsString())
                .isEqualTo("say salut");
    }

    @Test
    void credentialsLoginOnceThenRefreshOn401() {
        AtomicInteger logins = new AtomicInteger();
        api.on("POST /api/v1/auth/login", (r, ex) -> {
            logins.incrementAndGet();
            FakeController.json(ex, 200, "{\"accessToken\":\"a1\",\"refreshToken\":\"r1\"}");
        });
        api.on("POST /api/v1/auth/refresh", (r, ex) -> {
            assertThat(r.text()).contains("r1");
            FakeController.json(ex, 200, "{\"accessToken\":\"a2\",\"refreshToken\":\"r2\"}");
        });
        AtomicInteger calls = new AtomicInteger();
        api.on("GET /api/v1/players", (r, ex) -> {
            // a1 est accepté une fois puis « expire »
            boolean ok = "Bearer a2".equals(r.header("Authorization"))
                    || ("Bearer a1".equals(r.header("Authorization")) && calls.getAndIncrement() == 0);
            if (ok) {
                FakeController.json(ex, 200, "{\"items\":[{\"name\":\"Notch\"}]}");
            } else {
                FakeController.json(ex, 401, "{\"code\":\"Unauthorized\",\"message\":\"expiré\",\"details\":{}}");
            }
        });
        KsmcClient c = KsmcClient.builder(api.url()).credentials("admin", "pw")
                .transport(new UrlConnectionTransport(5000)).build();

        assertThat(c.players().list()).hasSize(1);
        assertThat(c.players().list().get(0).get("name").getAsString()).isEqualTo("Notch");
        assertThat(logins).hasValue(1);
        assertThat(api.requests("POST", "/api/v1/auth/refresh")).hasSize(1);
    }

    @Test
    void failedRefreshFallsBackToLogin() {
        AtomicInteger logins = new AtomicInteger();
        api.on("POST /api/v1/auth/login", (r, ex) -> FakeController.json(ex, 200,
                "{\"accessToken\":\"a" + logins.incrementAndGet() + "\",\"refreshToken\":\"r\"}"));
        api.json("POST /api/v1/auth/refresh", 401, "{\"code\":\"Unauthorized\",\"message\":\"non\",\"details\":{}}");
        api.on("GET /api/v1/auth/me", (r, ex) -> {
            if ("Bearer a2".equals(r.header("Authorization"))) {
                FakeController.json(ex, 200, "{\"name\":\"admin\"}");
            } else {
                FakeController.json(ex, 401, "{\"code\":\"Unauthorized\",\"message\":\"x\",\"details\":{}}");
            }
        });
        KsmcClient c = KsmcClient.builder(api.url()).credentials("admin", "pw")
                .transport(new JdkHttpTransport(5000)).build();

        assertThat(c.auth().me().get("name").getAsString()).isEqualTo("admin");
        assertThat(logins).hasValue(2);
    }

    @ParameterizedTest
    @MethodSource("transports")
    void apiErrorsAreTyped(String transport) {
        api.json("DELETE /api/v1/services/lobby-1", 403,
                "{\"code\":\"Forbidden\",\"message\":\"permission manquante\",\"details\":{\"permission\":\"ksmc.service.delete\"}}");

        assertThatThrownBy(() -> client(transport, "t").services().delete("lobby-1"))
                .isInstanceOfSatisfying(KsmcApiException.class, e -> {
                    assertThat(e.status()).isEqualTo(403);
                    assertThat(e.code()).isEqualTo("Forbidden");
                    assertThat(e.apiMessage()).isEqualTo("permission manquante");
                    assertThat(e.details().get("permission").getAsString()).isEqualTo("ksmc.service.delete");
                });
    }

    @Test
    void nonJsonErrorKeepsStatus() {
        api.on("GET /api/v1/tasks/x", (r, ex) -> FakeController.text(ex, 502, "text/html", "<h1>Bad Gateway</h1>"));
        assertThatThrownBy(() -> client("jdk", "t").tasks().get("x"))
                .isInstanceOfSatisfying(KsmcApiException.class, e -> {
                    assertThat(e.status()).isEqualTo(502);
                    assertThat(e.code()).isEqualTo("Http502");
                });
    }

    @Test
    void networkFailureIsKsmcException() {
        String url = api.url();
        api.close();
        KsmcClient c = KsmcClient.builder(url).transport(new JdkHttpTransport(2000)).build();
        assertThatThrownBy(() -> c.players().list()).isInstanceOf(KsmcException.class)
                .isNotInstanceOf(KsmcApiException.class).hasMessageContaining("GET /api/v1/players");
    }

    @ParameterizedTest
    @MethodSource("transports")
    void listAllFollowsContinueTokens(String transport) {
        api.on("GET /api/v1/tasks", (r, ex) -> {
            if (r.rawQuery() != null && r.rawQuery().contains("continue=c1")) {
                FakeController.json(ex, 200, "{\"items\":[{\"metadata\":{\"name\":\"b\"}}],\"continue\":null}");
            } else {
                assertThat(r.rawQuery()).contains("labelSelector=env%3Dprod");
                FakeController.json(ex, 200, "{\"items\":[{\"metadata\":{\"name\":\"a\"}}],\"continue\":\"c1\"}");
            }
        });
        List<JsonObject> all = client(transport, "t").tasks().listAll(ListOptions.create().labelSelector("env=prod"));
        assertThat(all).extracting(KsmcJson::name).containsExactly("a", "b");
    }

    @ParameterizedTest
    @MethodSource("transports")
    void patchWorksOnBothTransportsWithIfMatch(String transport) {
        api.json("PATCH /api/v1/tasks/lobby", 200, "{\"metadata\":{\"name\":\"lobby\",\"resourceVersion\":\"8\"}}");
        JsonObject changes = JsonParser.parseString("{\"spec\":{\"minServices\":2}}").getAsJsonObject();
        if (transport.equals("urlconnection") && Runtime.version().feature() >= 16) {
            // réflexion fermée à partir de Java 16 ; ce transport ne sert que de Java 8 à 10 (java.net.http ensuite)
            assertThatThrownBy(() -> client(transport, "t").tasks().patch("lobby", changes, "7"))
                    .hasMessageContaining("Java 11");
            return;
        }

        JsonObject r = client(transport, "t").tasks().patch("lobby", changes, "7");

        assertThat(KsmcJson.resourceVersion(r)).isEqualTo("8");
        FakeController.Request req = api.requests.get(0);
        assertThat(req.method()).isEqualTo("PATCH");
        assertThat(req.header("If-Match")).isEqualTo("\"7\"");
        assertThat(req.text()).isEqualTo("{\"spec\":{\"minServices\":2}}");
    }

    @ParameterizedTest
    @MethodSource("transports")
    void templateFilesKeepSlashesAndEncodeSegments(String transport) throws Exception {
        api.json("PUT /api/v1/templates/lobby/default/files/plugins/my%20file.yml", 201, "{}");
        api.on("GET /api/v1/templates/lobby/default/files/plugins/my%20file.yml",
                (r, ex) -> FakeController.text(ex, 200, "application/octet-stream", "a: 1"));

        KsmcClient c = client(transport, "t");
        c.templates().writeFile("lobby/default", "plugins/my file.yml", Body.of("a: 1"));

        assertThat(api.requests.get(0).text()).isEqualTo("a: 1");
        assertThat(new String(c.templates().readFile("lobby/default", "/plugins/my file.yml"), StandardCharsets.UTF_8))
                .isEqualTo("a: 1");
    }

    @ParameterizedTest
    @MethodSource("transports")
    void uploadFromFile(String transport) throws Exception {
        java.nio.file.Path jar = java.nio.file.Files.createTempFile("spigot", ".jar");
        java.nio.file.Files.write(jar, new byte[] {1, 2, 3, 4});
        api.json("PUT /api/v1/software/mon-spigot/uploads/1.21.4", 201, "{\"version\":\"1.21.4\"}");

        client(transport, "t").software().upload("mon-spigot", "1.21.4", Body.of(jar));

        FakeController.Request req = api.requests.get(0);
        assertThat(req.body()).containsExactly(1, 2, 3, 4);
        assertThat(req.header("Content-Type")).isEqualTo("application/java-archive");
    }

    @Test
    void logsAreText() {
        api.on("GET /api/v1/services/lobby-1/logs",
                (r, ex) -> FakeController.text(ex, 200, "text/plain", "ligne 1\nligne 2\n"));
        assertThat(client("jdk", "t").services().logs("lobby-1", 2, true)).isEqualTo("ligne 1\nligne 2\n");
        assertThat(api.requests.get(0).rawQuery()).isEqualTo("lines=2&previous=true");
    }

    @Test
    void sendBodyHasOnlyTheChosenTarget() {
        api.json("POST /api/v1/players/Notch/send", 200, "{\"player\":\"Notch\",\"action\":\"send\"}");
        client("jdk", "t").players().sendToTask("Notch", "bedwars");
        assertThat(api.requests.get(0).text()).isEqualTo("{\"task\":\"bedwars\"}");
    }

    @Test
    void changePasswordAdoptsTheNewSession() {
        api.json("POST /api/v1/auth/password", 200, "{\"accessToken\":\"new\",\"refreshToken\":\"r\"}");
        api.json("GET /api/v1/auth/me", 200, "{\"name\":\"admin\"}");
        KsmcClient c = client("jdk", "old");
        c.auth().changePassword("a", "b");
        c.auth().me();
        assertThat(api.requests("GET", "/api/v1/auth/me").get(0).header("Authorization")).isEqualTo("Bearer new");
    }

    @Test
    void freeRequestForModuleRoutes() {
        api.json("GET /api/v1/modules/shop/items", 200, "[{\"id\":1}]");
        assertThat(client("jdk", "t").request("GET", "/api/v1/modules/shop/items", null, null).getAsJsonArray())
                .hasSize(1);
    }

    @Test
    void websocketNeedsJava11Transport() {
        KsmcClient c = client("urlconnection", "t");
        assertThatThrownBy(() -> c.services().console("lobby-1", 10, line -> { }))
                .isInstanceOf(UnsupportedOperationException.class).hasMessageContaining("Java 11");
    }
}
