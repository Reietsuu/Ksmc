package io.ksmc.client;

import com.google.gson.JsonObject;
import java.util.List;

/** Joueurs connectés au réseau (nom ou UUID). */
public final class Players {
    private static final String BASE = KsmcClient.API + "/players";
    private final KsmcClient client;

    Players(KsmcClient client) {
        this.client = client;
    }

    @Op("GET /api/v1/players")
    public List<JsonObject> list() {
        return KsmcJson.items(client.call("GET", BASE, null, null));
    }

    /** Joueur connecté : proxy, serveur... ({@link KsmcApiException} 404 s'il n'est pas en ligne). */
    @Op("GET /api/v1/players/{player}")
    public JsonObject get(String player) {
        return client.object("GET", path(player), null, null);
    }

    @Op("POST /api/v1/players/{player}/kick")
    public JsonObject kick(String player, String reason) {
        JsonObject body = new JsonObject();
        body.addProperty("reason", reason);
        return client.object("POST", path(player) + "/kick", null, body);
    }

    /** Message dans le chat du joueur (codes couleur {@code &}). */
    @Op("POST /api/v1/players/{player}/message")
    public JsonObject message(String player, String text) {
        JsonObject body = new JsonObject();
        body.addProperty("text", text);
        return client.object("POST", path(player) + "/message", null, body);
    }

    /** Envoie le joueur sur ce service. */
    public JsonObject sendToService(String player, String service) {
        return send(player, service, null);
    }

    /** Envoie le joueur sur le meilleur service de cette task. */
    public JsonObject sendToTask(String player, String task) {
        return send(player, null, task);
    }

    /** Envoie le joueur sur un service, ou sur un service de la task ; un seul des deux. */
    @Op("POST /api/v1/players/{player}/send")
    public JsonObject send(String player, String service, String task) {
        JsonObject body = new JsonObject();
        if (service != null) {
            body.addProperty("service", service);
        }
        if (task != null) {
            body.addProperty("task", task);
        }
        return client.object("POST", path(player) + "/send", null, body);
    }

    /** Titre à l'écran ({@code subtitle} facultatif). */
    @Op("POST /api/v1/players/{player}/title")
    public JsonObject title(String player, String title, String subtitle) {
        JsonObject body = new JsonObject();
        body.addProperty("title", title);
        if (subtitle != null) {
            body.addProperty("subtitle", subtitle);
        }
        return client.object("POST", path(player) + "/title", null, body);
    }

    private static String path(String player) {
        return BASE + "/" + KsmcClient.encode(player);
    }
}
