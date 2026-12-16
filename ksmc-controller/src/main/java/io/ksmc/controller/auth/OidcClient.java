package io.ksmc.controller.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Client OpenID Connect : « authorization code » avec PKCE. Le jeton d'identité vient directement du fournisseur en HTTPS : sa signature
 * n'a pas à être vérifiée (OpenID Connect Core, 3.1.3.7), contrairement à son émetteur, son destinataire, sa durée et son {@code nonce}.
 */
public final class OidcClient {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final Duration DISCOVERY_TTL = Duration.ofHours(1);
    /** Écart d'horloge toléré avec le fournisseur. */
    private static final long SKEW_SECONDS = 60;

    private final OidcSettings settings;
    private final Clock clock;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(TIMEOUT).followRedirects(HttpClient.Redirect.NEVER).build();
    private volatile Discovery discovery;

    private record Discovery(String authorization, String token, boolean secretInBody, Instant expires) {
    }

    /** Utilisateur reconnu par le fournisseur. {@code subject} est stable, {@code name} peut changer. */
    public record Identity(String subject, String name, List<String> groups) {
    }

    public OidcClient(OidcSettings settings, Clock clock) {
        this.settings = settings;
        this.clock = clock;
    }

    public OidcSettings settings() {
        return settings;
    }

    private Discovery discover() throws IOException {
        Discovery d = discovery;
        if (d != null && clock.instant().isBefore(d.expires())) {
            return d;
        }
        String url = settings.issuer().replaceAll("/+$", "") + "/.well-known/openid-configuration";
        JsonNode json = send(HttpRequest.newBuilder(URI.create(url)));
        if (!settings.issuer().equals(json.path("issuer").asText())) {
            throw new IOException("émetteur annoncé différent de auth.oidc.issuer : " + json.path("issuer").asText());
        }
        String authorization = json.path("authorization_endpoint").asText();
        String token = json.path("token_endpoint").asText();
        OidcSettings.requireHttps("authorization_endpoint", authorization);
        OidcSettings.requireHttps("token_endpoint", token);
        List<String> methods = new ArrayList<>();
        json.path("token_endpoint_auth_methods_supported").forEach(m -> methods.add(m.asText()));
        d = new Discovery(authorization, token, !methods.isEmpty() && !methods.contains("client_secret_basic"),
                clock.instant().plus(DISCOVERY_TTL));
        discovery = d;
        return d;
    }

    /** Adresse de connexion chez le fournisseur. */
    public String authorizationUrl(String state, String nonce, String verifier) throws IOException {
        String endpoint = discover().authorization();
        Map<String, String> q = new LinkedHashMap<>();
        q.put("response_type", "code");
        q.put("client_id", settings.clientId());
        q.put("redirect_uri", settings.redirectUri());
        q.put("scope", settings.scopes());
        q.put("state", state);
        q.put("nonce", nonce);
        q.put("code_challenge", challenge(verifier));
        q.put("code_challenge_method", "S256");
        return endpoint + (endpoint.contains("?") ? "&" : "?") + form(q);
    }

    /** Échange le code reçu contre l'identité de l'utilisateur. */
    public Identity exchange(String code, String nonce, String verifier) throws IOException {
        Discovery d = discover();
        Map<String, String> f = new LinkedHashMap<>();
        f.put("grant_type", "authorization_code");
        f.put("code", code);
        f.put("redirect_uri", settings.redirectUri());
        f.put("code_verifier", verifier);
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(d.token()))
                .header("Content-Type", "application/x-www-form-urlencoded").header("Accept", "application/json");
        boolean secret = settings.clientSecret() != null && !settings.clientSecret().isBlank();
        if (secret && !d.secretInBody()) {
            String pair = enc(settings.clientId()) + ":" + enc(settings.clientSecret());
            request.header("Authorization", "Basic " + Base64.getEncoder().encodeToString(pair.getBytes(StandardCharsets.UTF_8)));
        } else {
            f.put("client_id", settings.clientId());
            if (secret) {
                f.put("client_secret", settings.clientSecret());
            }
        }
        JsonNode answer = send(request.POST(HttpRequest.BodyPublishers.ofString(form(f))));
        String[] parts = answer.path("id_token").asText().split("\\.");
        if (parts.length != 3) {
            throw new IOException("réponse du fournisseur sans id_token");
        }
        JsonNode claims;
        try {
            claims = JSON.readTree(Base64.getUrlDecoder().decode(parts[1]));
        } catch (IllegalArgumentException e) {
            throw new IOException("id_token illisible", e);
        }
        return identity(claims, nonce);
    }

    Identity identity(JsonNode claims, String nonce) throws IOException {
        if (!settings.issuer().equals(claims.path("iss").asText())) {
            throw new IOException("id_token d'un autre émetteur : " + claims.path("iss").asText());
        }
        List<String> audience = strings(claims.path("aud"));
        if (!audience.contains(settings.clientId())
                || (audience.size() > 1 || claims.has("azp")) && !settings.clientId().equals(claims.path("azp").asText())) {
            throw new IOException("id_token destiné à une autre application");
        }
        if (claims.path("exp").asLong(0) + SKEW_SECONDS <= clock.instant().getEpochSecond()) {
            throw new IOException("id_token expiré");
        }
        if (!nonce.equals(claims.path("nonce").asText())) {
            throw new IOException("id_token d'une autre demande de connexion");
        }
        String subject = claims.path("sub").asText();
        String name = claims.path(settings.usernameClaim()).asText();
        if (subject.isEmpty() || name.isEmpty()) {
            throw new IOException("id_token sans sub ou sans " + settings.usernameClaim());
        }
        if ("email".equals(settings.usernameClaim()) && !claims.path("email_verified").asBoolean(true)) {
            throw new IOException("adresse e-mail non vérifiée par le fournisseur");
        }
        return new Identity(settings.issuer() + "|" + subject, name, strings(claims.path(settings.groupsClaim())));
    }

    private static List<String> strings(JsonNode node) {
        List<String> out = new ArrayList<>();
        if (node.isArray()) {
            node.forEach(n -> out.add(n.asText()));
        } else if (node.isTextual()) {
            out.add(node.asText());
        }
        return out;
    }

    private JsonNode send(HttpRequest.Builder request) throws IOException {
        HttpRequest r = request.timeout(TIMEOUT).build();
        HttpResponse<String> response;
        try {
            response = http.send(r, HttpResponse.BodyHandlers.ofString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrompu", e);
        }
        JsonNode json;
        try {
            json = JSON.readTree(response.body());
        } catch (IOException e) {
            json = null;
        }
        if (response.statusCode() != 200 || json == null || !json.isObject()) {
            // Jamais le corps entier : il pourrait contenir des jetons.
            throw new IOException("HTTP " + response.statusCode() + " de " + r.uri().getHost()
                    + (json == null ? "" : " : " + json.path("error").asText() + " " + json.path("error_description").asText()));
        }
        return json;
    }

    static String challenge(String verifier) {
        try {
            return Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String form(Map<String, String> values) {
        return values.entrySet().stream().map(e -> e.getKey() + "=" + enc(e.getValue())).collect(Collectors.joining("&"));
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }
}
