package io.ksmc.client;

import com.google.gson.JsonObject;
import java.util.List;

/** Comptes (administrateur : permission {@code ksmc.account.manage}). */
public final class Accounts {
    private static final String BASE = KsmcClient.API + "/accounts";
    private final KsmcClient client;

    Accounts(KsmcClient client) {
        this.client = client;
    }

    @Op("GET /api/v1/accounts")
    public List<JsonObject> list() {
        return KsmcJson.items(client.call("GET", BASE, null, null));
    }

    /** {@code mustChangePassword} : changement imposé à la première connexion. */
    @Op("POST /api/v1/accounts")
    public JsonObject create(String name, String password, List<String> roles, boolean mustChangePassword) {
        JsonObject body = new JsonObject();
        body.addProperty("name", name);
        body.addProperty("password", password);
        body.add("roles", KsmcJson.strings(roles));
        body.addProperty("mustChangePassword", mustChangePassword);
        return client.object("POST", BASE, null, body);
    }

    /** Supprime le compte et ses jetons. */
    @Op("DELETE /api/v1/accounts/{name}")
    public void delete(String name) {
        client.call("DELETE", path(name), null, null);
    }

    /** Nouveau mot de passe, à changer à la prochaine connexion. */
    @Op("PUT /api/v1/accounts/{name}/password")
    public void resetPassword(String name, String password) {
        JsonObject body = new JsonObject();
        body.addProperty("password", password);
        client.call("PUT", path(name) + "/password", null, body);
    }

    @Op("PUT /api/v1/accounts/{name}/roles")
    public void setRoles(String name, List<String> roles) {
        JsonObject body = new JsonObject();
        body.add("roles", KsmcJson.strings(roles));
        client.call("PUT", path(name) + "/roles", null, body);
    }

    private static String path(String name) {
        return BASE + "/" + KsmcClient.encode(name);
    }
}
