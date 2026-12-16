package io.ksmc.controller.http;

import io.javalin.config.RoutesConfig;
import io.javalin.http.Context;
import io.ksmc.controller.auth.AccountStore;
import io.ksmc.controller.auth.Jwt;
import io.ksmc.controller.auth.LoginRateLimiter;
import io.ksmc.controller.auth.OidcClient;
import io.ksmc.controller.auth.OidcSettings;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Connexion unique (OpenID Connect) du dashboard : départ vers le fournisseur, retour, puis échange contre une session Ksmc. L'état est dans
 * un cookie signé, illisible par les scripts : aucun jeton ne passe dans une adresse, et n'importe quelle réplique du controller peut répondre.
 */
public final class OidcApi implements HttpRoutes {
    private static final Logger LOG = LoggerFactory.getLogger(OidcApi.class);
    private static final String COOKIE = "ksmc_oidc";
    private static final Duration LOGIN_TTL = Duration.ofMinutes(10);
    private static final Duration EXCHANGE_TTL = Duration.ofMinutes(1);

    private final OidcClient oidc;
    private final AccountStore accounts;
    private final AuthApi auth;
    private final Jwt jwt;
    private final LoginRateLimiter perAddress;
    private final AuditLog audit;

    /** @param oidc {@code null} si la connexion unique n'est pas configurée */
    public OidcApi(OidcClient oidc, AccountStore accounts, AuthApi auth, Jwt jwt, LoginRateLimiter perAddress, AuditLog audit) {
        this.oidc = oidc;
        this.accounts = accounts;
        this.auth = auth;
        this.jwt = jwt;
        this.perAddress = perAddress;
        this.audit = audit;
    }

    @Override
    public void register(RoutesConfig routes) {
        routes.get("/api/v1/auth/methods", ctx -> ctx.json(oidc == null ? Map.of("password", true)
                : Map.of("password", true, "oidc", Map.of("name", oidc.settings().name()))));
        routes.get("/api/v1/auth/oidc/start", this::start);
        routes.get("/api/v1/auth/oidc/callback", this::callback);
        routes.post("/api/v1/auth/oidc/session", this::session);
    }

    private OidcClient enabled() {
        if (oidc == null) {
            throw ApiException.notFound("connexion unique non configurée");
        }
        return oidc;
    }

    private void start(Context ctx) {
        String state = AccountStore.random(32);
        String nonce = AccountStore.random(32);
        String verifier = AccountStore.random(64);
        try {
            String url = enabled().authorizationUrl(state, nonce, verifier);
            cookie(ctx, jwt.sign("login", "oidc-login", LOGIN_TTL, Map.of("state", state, "nonce", nonce, "verifier", verifier)), LOGIN_TTL);
            ctx.redirect(url);
        } catch (IOException e) {
            LOG.warn("Connexion unique : fournisseur injoignable : {}", e.toString());
            failed(ctx, "unavailable");
        }
    }

    private void callback(Context ctx) {
        OidcClient client = enabled();
        String address = "ip:" + ctx.ip();
        if (perAddress.retryAfter(address) > 0) {
            failed(ctx, "rate");
            return;
        }
        var claims = jwt.verify(ctx.cookie(COOKIE), "oidc-login").orElse(null);
        String code = ctx.queryParam("code");
        if (claims == null || code == null || !claims.get("state").equals(ctx.queryParam("state"))) {
            // Annulé chez le fournisseur, page restée ouverte trop longtemps, ou retour qui ne vient pas de ce navigateur.
            perAddress.failure(address);
            failed(ctx, ctx.queryParam("error") != null ? "refused" : "expired");
            return;
        }
        OidcClient.Identity who;
        try {
            who = client.exchange(code, (String) claims.get("nonce"), (String) claims.get("verifier"));
        } catch (IOException e) {
            perAddress.failure(address);
            LOG.warn("Connexion unique refusée : {}", e.getMessage());
            failed(ctx, "invalid");
            return;
        }
        String user;
        try {
            user = accounts.ssoLogin(who.subject(), who.name(), roles(client.settings(), who.groups()), client.settings().defaultRole());
        } catch (IllegalStateException e) {
            LOG.warn("Connexion unique de {} refusée : {}", who.name(), e.getMessage());
            audit.record(who.name(), "auth.sso", who.name(), "denied", e.getMessage());
            failed(ctx, "denied");
            return;
        }
        audit.record(user, "auth.sso", user, "ok", ctx.ip());
        cookie(ctx, jwt.sign(user, "oidc-session", EXCHANGE_TTL, Map.of()), EXCHANGE_TTL);
        ctx.redirect(client.settings().publicUrl() + "/login?sso=1");
    }

    /** Rôles donnés par les groupes ; {@code null} si les rôles se gèrent dans Ksmc. */
    private static List<String> roles(OidcSettings s, List<String> groups) {
        if (s.roles().isEmpty()) {
            return null;
        }
        List<String> out = new ArrayList<>();
        s.roles().forEach((group, role) -> {
            if (groups.contains(group) && !out.contains(role)) {
                out.add(role);
            }
        });
        return out;
    }

    /** Dernière étape, appelée par le dashboard : le cookie posé au retour devient une session. */
    private void session(Context ctx) {
        enabled();
        String user = jwt.verify(ctx.cookie(COOKIE), "oidc-session").map(c -> (String) c.get("sub"))
                .orElseThrow(() -> new ApiException(401, "Unauthorized", "connexion unique expirée : recommencez"));
        cookie(ctx, "", Duration.ZERO);
        if (accounts.account(user).isEmpty()) {
            throw new ApiException(401, "Unauthorized", "compte supprimé");
        }
        ctx.json(new LinkedHashMap<>(auth.session(user, false)));
    }

    private void failed(Context ctx, String reason) {
        cookie(ctx, "", Duration.ZERO);
        ctx.redirect(enabled().settings().publicUrl() + "/login?sso_error=" + reason);
    }

    /** {@code Lax} : envoyé au retour du fournisseur, jamais avec une requête POST venue d'un autre site. */
    private void cookie(Context ctx, String value, Duration ttl) {
        ctx.header("Set-Cookie", COOKIE + "=" + value + "; Path=/api/v1/auth/oidc; Max-Age=" + ttl.toSeconds() + "; HttpOnly; SameSite=Lax"
                + (oidc.settings().secure() ? "; Secure" : ""));
        ctx.header("Cache-Control", "no-store");
    }
}
