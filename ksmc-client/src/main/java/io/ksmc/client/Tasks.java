package io.ksmc.client;

import com.google.gson.JsonObject;

/** Tasks (modèles de services : lobby, bedwars...). */
public final class Tasks extends Resources {

    Tasks(KsmcClient client) {
        super(client, "tasks");
    }

    /** Active ou retire la maintenance : seuls les joueurs autorisés entrent. */
    @Op("POST /api/v1/tasks/{name}/maintenance")
    public JsonObject maintenance(String name, boolean enabled) {
        JsonObject body = new JsonObject();
        body.addProperty("enabled", enabled);
        return client.object("POST", path(name) + "/maintenance", null, body);
    }

    /** Démarre {@code count} services en plus ; la réponse donne leurs noms. */
    @Op("POST /api/v1/tasks/{name}/start")
    public JsonObject start(String name, int count) {
        JsonObject body = new JsonObject();
        body.addProperty("count", count);
        return client.object("POST", path(name) + "/start", null, body);
    }
}
