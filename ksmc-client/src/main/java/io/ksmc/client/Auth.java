package io.ksmc.client;

import com.google.gson.JsonObject;
import java.util.Collections;
import java.util.List;

/** Connexion, session, mot de passe et jetons d'API. */
public final class Auth {
    private static final String BASE = KsmcClient.API + "/auth";
    private final KsmcClient client;

    Auth(KsmcClient client) {
        this.client = client;
    }

    /**
     * Ouvre une session et l'adopte pour les requêtes suivantes. Inutile avec
     * {@link KsmcClient.Builder#credentials} (connexion automatique) ; renvoie {@code accessToken},
     * {@code refreshToken}, {@code mustChangePassword}...
     */
    @Op("POST /api/v1/auth/login")
    public JsonObject login(String user, String password) {
        JsonObject body = new JsonObject();
        body.addProperty("username", user);
        body.addProperty("password", password);
        JsonObject session = client.object("POST", BASE + "/login", null, body);
        client.session(session);
        return session;
    }

    /** Renouvelle la session avec ce jeton de renouvellement et l'adopte. */
    @Op("POST /api/v1/auth/refresh")
    public JsonObject refresh(String refreshToken) {
        JsonObject body = new JsonObject();
        body.addProperty("refreshToken", refreshToken);
        JsonObject session = client.object("POST", BASE + "/refresh", null, body);
        client.session(session);
        return session;
    }

    /** Utilisateur courant et ses permissions. */
    @Op("GET /api/v1/auth/me")
    public JsonObject me() {
        return client.object("GET", BASE + "/me", null, null);
    }

    /** Moyens de connexion proposés (mot de passe, connexion unique). */
    @Op("GET /api/v1/auth/methods")
    public JsonObject methods() {
        return client.object("GET", BASE + "/methods", null, null);
    }

    /** Change son mot de passe (obligatoire à la première connexion) ; la nouvelle session est adoptée. */
    @Op("POST /api/v1/auth/password")
    public JsonObject changePassword(String currentPassword, String newPassword) {
        JsonObject body = new JsonObject();
        body.addProperty("currentPassword", currentPassword);
        body.addProperty("newPassword", newPassword);
        JsonObject session = client.object("POST", BASE + "/password", null, body);
        client.session(session);
        return session;
    }

    /** Ses jetons d'API. */
    public List<JsonObject> tokens() {
        return tokens(false);
    }

    /** {@code all} : les jetons de tous les comptes (administrateur). */
    @Op("GET /api/v1/auth/tokens")
    public List<JsonObject> tokens(boolean all) {
        return KsmcJson.items(client.call("GET", BASE + "/tokens", KsmcClient.query("all", all ? "true" : null), null));
    }

    /**
     * Crée un jeton d'API ({@code expiresInDays} {@code null} : sans expiration). Le jeton ({@code token}) n'est
     * renvoyé qu'ici.
     */
    @Op("POST /api/v1/auth/tokens")
    public JsonObject createToken(String name, Integer expiresInDays) {
        JsonObject body = new JsonObject();
        body.addProperty("name", name);
        if (expiresInDays != null) {
            body.addProperty("expiresInDays", expiresInDays);
        }
        return client.object("POST", BASE + "/tokens", null, body);
    }

    @Op("DELETE /api/v1/auth/tokens/{id}")
    public void revokeToken(String id) {
        client.call("DELETE", BASE + "/tokens/" + KsmcClient.encode(id), null, null);
    }

    /** Adresse à ouvrir dans un navigateur pour la connexion unique (OpenID Connect). */
    @Op("GET /api/v1/auth/oidc/start")
    public String oidcStartUrl() {
        return client.url(BASE + "/oidc/start", null);
    }

    /** Adresse de retour du fournisseur, à déclarer chez lui ({@code code} et {@code state} : ceux qu'il renvoie). */
    @Op("GET /api/v1/auth/oidc/callback")
    public String oidcCallbackUrl(String code, String state) {
        return client.url(BASE + "/oidc/callback", KsmcClient.query("code", code, "state", state));
    }

    /**
     * Dernière étape de la connexion unique : échange le cookie posé par le retour du fournisseur ({@code Cookie} complet,
     * {@code nom=valeur}) contre une session, adoptée.
     */
    @Op("POST /api/v1/auth/oidc/session")
    public JsonObject oidcSession(String cookie) {
        JsonObject session = client.withHeaders("POST", BASE + "/oidc/session", null,
                Collections.singletonMap("Cookie", cookie));
        client.session(session);
        return session;
    }
}
