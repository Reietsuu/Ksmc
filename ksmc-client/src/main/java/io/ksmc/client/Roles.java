package io.ksmc.client;

import com.google.gson.JsonObject;
import java.util.List;

/** Rôles : ensembles de permissions donnés aux comptes. */
public final class Roles {
    private static final String BASE = KsmcClient.API + "/roles";
    private final KsmcClient client;

    Roles(KsmcClient client) {
        this.client = client;
    }

    /** Rôles et leurs permissions. */
    @Op("GET /api/v1/roles")
    public JsonObject list() {
        return client.object("GET", BASE, null, null);
    }

    /** Crée ou remplace un rôle ({@code ksmc.service.*}, {@code ksmc.player.action}...). */
    @Op("PUT /api/v1/roles/{name}")
    public void put(String name, List<String> permissions) {
        JsonObject body = new JsonObject();
        body.add("permissions", KsmcJson.strings(permissions));
        client.call("PUT", path(name), null, body);
    }

    /** Supprime un rôle qu'aucun compte n'a. */
    @Op("DELETE /api/v1/roles/{name}")
    public void delete(String name) {
        client.call("DELETE", path(name), null, null);
    }

    private static String path(String name) {
        return BASE + "/" + KsmcClient.encode(name);
    }
}
