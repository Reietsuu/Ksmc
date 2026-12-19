package io.ksmc.client;

import com.google.gson.JsonObject;
import java.util.List;

/**
 * Modules du controller. Les routes propres à un module ({@code /api/v1/modules/<id>/...}) s'appellent avec
 * {@link KsmcClient#request}.
 */
public final class Modules extends Resources {

    Modules(KsmcClient client) {
        super(client, "modules");
    }

    /** Commandes CLI déclarées par un module actif. */
    @Op("GET /api/v1/modules/{id}/cli")
    public List<JsonObject> cliCommands(String id) {
        return KsmcJson.items(client.call("GET", path(id) + "/cli", null, null));
    }
}
