package io.ksmc.controller.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.server.mock.EnableKubernetesMockClient;
import io.ksmc.api.module.ExtensionRegistry;
import io.ksmc.controller.auth.AccountStore;
import io.ksmc.controller.auth.Jwt;
import io.ksmc.controller.auth.LoginRateLimiter;
import io.ksmc.controller.auth.OidcClient;
import io.ksmc.controller.auth.OidcSettings;
import io.ksmc.controller.health.HealthRegistry;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Connexion unique contre un faux fournisseur OpenID Connect. */
@EnableKubernetesMockClient(crud = true)
class OidcApiTest {
    KubernetesClient client;
    static final ObjectMapper JSON = new ObjectMapper();
    final HttpClient http = HttpClient.newHttpClient();
    final AuthApiTest.MutableClock clock = new AuthApiTest.MutableClock();
    final Map<String, Object> claims = new LinkedHashMap<>();
    com.sun.net.httpserver.HttpServer provider;
    Map<String, String> tokenRequest;
    String tokenAuthorization;
    String issuer;
    AccountStore accounts;
    HttpServer server;

    @BeforeEach
    void setUp() throws Exception {
        provider = com.sun.net.httpserver.HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        issuer = "http://127.0.0.1:" + provider.getAddress().getPort() + "/realms/jeu";
        provider.createContext("/realms/jeu/.well-known/openid-configuration", x -> answer(x, Map.of("issuer", issuer,
                "authorization_endpoint", issuer + "/auth", "token_endpoint", issuer + "/token")));
        provider.createContext("/realms/jeu/token", x -> {
            tokenRequest = query(new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            tokenAuthorization = x.getRequestHeaders().getFirst("Authorization");
            String payload = Base64.getUrlEncoder().withoutPadding().encodeToString(JSON.writeValueAsBytes(claims));
            answer(x, Map.of("id_token", "e30." + payload + ".c2ln"));
        });
        provider.start();
        accounts = new AccountStore(client, "test", clock);
        accounts.bootstrap("initial-password-123");
        start(Map.of("staff", "operator", "chefs", "admin"), "");
    }

    void start(Map<String, String> roles, String defaultRole) {
        if (server != null) {
            server.close();
        }
        Jwt jwt = new Jwt("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8), clock);
        AuditLog audit = new AuditLog(null, "test", clock, List::of);
        LoginRateLimiter limiter = new LoginRateLimiter(10, Duration.ofMinutes(1), clock);
        AuthApi auth = new AuthApi(accounts, jwt, limiter, limiter, new ExtensionRegistry(), audit);
        OidcClient oidc = new OidcClient(new OidcSettings("Keycloak", issuer, "ksmc", "s3cret", "http://localhost:8080/", "openid profile",
                "preferred_username", "groups", roles, defaultRole), clock);
        server = new HttpServer(new HealthRegistry(), List.of(new ApiSupport(new SessionAuthenticator(accounts, jwt)), auth,
                new OidcApi(oidc, accounts, auth, jwt, limiter, audit))).start(0);
    }

    @AfterEach
    void tearDown() {
        server.close();
        provider.stop(0);
    }

    static void answer(com.sun.net.httpserver.HttpExchange x, Object body) throws java.io.IOException {
        byte[] b = JSON.writeValueAsBytes(body);
        x.sendResponseHeaders(200, b.length);
        x.getResponseBody().write(b);
        x.close();
    }

    static Map<String, String> query(String q) {
        Map<String, String> out = new LinkedHashMap<>();
        for (String pair : q.split("&")) {
            String[] kv = pair.split("=", 2);
            out.put(kv[0], URLDecoder.decode(kv[1], StandardCharsets.UTF_8));
        }
        return out;
    }

    HttpResponse<String> call(String method, String path, String cookie, String bearer, String body) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + path))
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        if (cookie != null) {
            b.header("Cookie", cookie);
        }
        if (bearer != null) {
            b.header("Authorization", "Bearer " + bearer);
        }
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    static String location(HttpResponse<?> r) {
        assertThat(r.statusCode()).isEqualTo(302);
        return r.headers().firstValue("Location").orElseThrow();
    }

    static String cookie(HttpResponse<?> r) {
        return r.headers().firstValue("Set-Cookie").orElseThrow().split(";")[0];
    }

    /** Parcours jusqu'au retour du fournisseur ; {@code changes} remplace des revendications du jeton. */
    HttpResponse<String> comeBack(String sub, String name, List<String> groups, Map<String, Object> changes) throws Exception {
        HttpResponse<String> start = call("GET", "/api/v1/auth/oidc/start", null, null, null);
        Map<String, String> q = query(URI.create(location(start)).getRawQuery());
        claims.clear();
        claims.putAll(Map.of("iss", issuer, "aud", "ksmc", "sub", sub, "preferred_username", name, "groups", groups,
                "nonce", q.get("nonce"), "exp", clock.instant().getEpochSecond() + 300));
        claims.putAll(changes);
        return call("GET", "/api/v1/auth/oidc/callback?code=abc&state=" + q.get("state"), cookie(start), null, null);
    }

    JsonNode session(HttpResponse<String> back) throws Exception {
        assertThat(location(back)).isEqualTo("http://localhost:8080/login?sso=1");
        HttpResponse<String> r = call("POST", "/api/v1/auth/oidc/session", cookie(back), null, null);
        assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
        return JSON.readTree(r.body());
    }

    @Test
    void groupsGiveRolesAtEachLogin() throws Exception {
        assertThat(call("GET", "/api/v1/auth/methods", null, null, null).body()).contains("\"name\":\"Keycloak\"");
        HttpResponse<String> start = call("GET", "/api/v1/auth/oidc/start", null, null, null);
        assertThat(start.headers().firstValue("Set-Cookie").orElseThrow()).contains("HttpOnly", "SameSite=Lax");
        Map<String, String> q = query(URI.create(location(start)).getRawQuery());
        assertThat(q).containsEntry("redirect_uri", "http://localhost:8080/api/v1/auth/oidc/callback")
                .containsEntry("code_challenge_method", "S256").containsEntry("client_id", "ksmc");

        JsonNode s = session(comeBack("42", "Ana Doe", List.of("staff", "autre"), Map.of()));
        assertThat(tokenAuthorization).isEqualTo("Basic " + Base64.getEncoder().encodeToString("ksmc:s3cret".getBytes(StandardCharsets.UTF_8)));
        assertThat(tokenRequest).containsEntry("code", "abc");
        assertThat(tokenRequest.get("code_verifier")).hasSize(64);
        assertThat(Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256")
                .digest(tokenRequest.get("code_verifier").getBytes(StandardCharsets.US_ASCII)))).hasSize(43);
        assertThat(s.get("mustChangePassword").asBoolean()).isFalse();
        assertThat(call("GET", "/api/v1/auth/me", null, s.get("accessToken").asText(), null).body()).contains("\"ana-doe\"", "ksmc.task.*");
        assertThat(accounts.authenticate("ana-doe", "")).isEmpty();
        assertThatThrownBy(() -> accounts.setPassword("ana-doe", "un-mot-de-passe", false)).hasMessageContaining("connexion unique");

        // Renommée et changée de groupe chez le fournisseur : même compte, nouveaux droits.
        session(comeBack("42", "Ana Martin", List.of("chefs"), Map.of()));
        assertThat(accounts.snapshot().users).containsOnlyKeys("admin", "ana-doe");
        assertThat(accounts.snapshot().users.get("ana-doe").roles).containsExactly("admin");

        // Sortie de tous les groupes : refusée, et ses jetons d'API n'ont plus de droits.
        String token = accounts.createToken("ana-doe", "ci", null).value();
        assertThat(location(comeBack("42", "Ana Martin", List.of(), Map.of()))).endsWith("/login?sso_error=denied");
        assertThat(accounts.authenticateToken(token).orElseThrow().permissions()).isEmpty();
    }

    @Test
    void aTakenNameNeverGivesAccessToTheAccount() throws Exception {
        assertThat(location(comeBack("666", "Admin", List.of("staff"), Map.of()))).endsWith("sso_error=denied");
        session(comeBack("1", "bob", List.of("staff"), Map.of()));
        assertThat(location(comeBack("2", "Bob", List.of("chefs"), Map.of()))).endsWith("sso_error=denied");
        assertThat(accounts.snapshot().users.get("bob").roles).containsExactly("operator");
    }

    @Test
    void foreignOrStaleAnswersAreRefused() throws Exception {
        for (Map<String, Object> wrong : List.<Map<String, Object>>of(Map.of("iss", "https://ailleurs.example"), Map.of("aud", "autre"),
                Map.of("aud", List.of("ksmc", "autre")), Map.of("nonce", "x"), Map.of("exp", 1000))) {
            assertThat(location(comeBack("42", "ana", List.of("staff"), wrong))).as(wrong.toString()).endsWith("sso_error=invalid");
        }
        HttpResponse<String> start = call("GET", "/api/v1/auth/oidc/start", null, null, null);
        assertThat(location(call("GET", "/api/v1/auth/oidc/callback?code=abc&state=x", cookie(start), null, null))).endsWith("expired");
        assertThat(location(call("GET", "/api/v1/auth/oidc/callback?error=access_denied", cookie(start), null, null))).endsWith("refused");
        // Le cookie du départ n'ouvre pas de session, un cookie absent non plus.
        assertThat(call("POST", "/api/v1/auth/oidc/session", cookie(start), null, null).statusCode()).isEqualTo(401);
        assertThat(call("POST", "/api/v1/auth/oidc/session", null, null, null).statusCode()).isEqualTo(401);
        assertThat(accounts.snapshot().users).containsOnlyKeys("admin");
    }

    @Test
    void theSessionEndsTwelveHoursAfterTheLogin() throws Exception {
        String refresh = session(comeBack("42", "ana", List.of("staff"), Map.of())).get("refreshToken").asText();
        for (int hour = 0; hour < 11; hour++) {
            clock.now = clock.now.plus(Duration.ofHours(1));
            HttpResponse<String> r = call("POST", "/api/v1/auth/refresh", null, null, "{\"refreshToken\":\"" + refresh + "\"}");
            assertThat(r.statusCode()).isEqualTo(200);
            refresh = JSON.readTree(r.body()).get("refreshToken").asText();
        }
        clock.now = clock.now.plus(Duration.ofMinutes(61));
        assertThat(call("POST", "/api/v1/auth/refresh", null, null, "{\"refreshToken\":\"" + refresh + "\"}").statusCode()).isEqualTo(401);
    }

    @Test
    void withoutMappingRolesAreManagedInKsmc() throws Exception {
        start(Map.of(), "viewer");
        session(comeBack("42", "ana", List.of("staff"), Map.of()));
        assertThat(accounts.snapshot().users.get("ana").roles).containsExactly("viewer");
        accounts.setRoles("ana", List.of("operator"));
        session(comeBack("42", "ana", List.of(), Map.of()));
        assertThat(accounts.snapshot().users.get("ana").roles).containsExactly("operator");
    }

    @Test
    void settingsAreChecked() {
        assertThat(OidcSettings.fromEnv(Map.of())).isEmpty();
        Map<String, String> env = new LinkedHashMap<>(Map.of("KSMC_OIDC_ISSUER", "http://sso.example.com", "KSMC_OIDC_CLIENT_ID", "ksmc",
                "KSMC_OIDC_PUBLIC_URL", "https://ksmc.example.com/", "KSMC_OIDC_ROLES", "{\"staff\":\"operator\"}"));
        assertThatThrownBy(() -> OidcSettings.fromEnv(env)).hasMessageContaining("https");
        env.put("KSMC_OIDC_ISSUER", "https://sso.example.com");
        assertThat(OidcSettings.fromEnv(env).orElseThrow().redirectUri()).isEqualTo("https://ksmc.example.com/api/v1/auth/oidc/callback");
        env.remove("KSMC_OIDC_ROLES");
        assertThatThrownBy(() -> OidcSettings.fromEnv(env)).hasMessageContaining("defaultRole");
    }
}
