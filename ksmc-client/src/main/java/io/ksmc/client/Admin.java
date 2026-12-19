package io.ksmc.client;

import com.google.gson.JsonObject;
import java.util.List;

/** Administration : audit, niveaux de log, permissions connues, description de l'API. */
public final class Admin {
    private final KsmcClient client;

    Admin(KsmcClient client) {
        this.client = client;
    }

    /** Journal d'audit, plus récent d'abord ; filtres {@code null} ignorés. */
    @Op("GET /api/v1/audit")
    public List<JsonObject> audit(String user, String action, String target, Integer limit) {
        return KsmcJson.items(client.call("GET", KsmcClient.API + "/audit",
                KsmcClient.query("user", user, "action", action, "target", target, "limit", limit), null));
    }

    /** Niveaux de log changés à chaud (logger vers niveau). */
    @Op("GET /api/v1/admin/loglevel")
    public JsonObject logLevels() {
        return client.object("GET", KsmcClient.API + "/admin/loglevel", null, null);
    }

    /** Change le niveau d'un logger ({@code io.ksmc}, {@code DEBUG}) sans redémarrer le controller. */
    @Op("PUT /api/v1/admin/loglevel")
    public JsonObject setLogLevel(String logger, String level) {
        JsonObject body = new JsonObject();
        body.addProperty("logger", logger);
        body.addProperty("level", level);
        return client.object("PUT", KsmcClient.API + "/admin/loglevel", null, body);
    }

    /** Permissions intégrées et celles des modules. */
    @Op("GET /api/v1/permissions")
    public JsonObject permissions() {
        return client.object("GET", KsmcClient.API + "/permissions", null, null);
    }

    /** Description OpenAPI 3 de l'API. */
    @Op("GET /api/v1/openapi.json")
    public JsonObject openApi() {
        return client.object("GET", KsmcClient.API + "/openapi.json", null, null);
    }

    /** Commandes CLI de tous les modules actifs. */
    @Op("GET /api/v1/cli/commands")
    public JsonObject cliCommands() {
        return client.object("GET", KsmcClient.API + "/cli/commands", null, null);
    }

    /** Pages du dashboard fournies par les modules. */
    @Op("GET /api/v1/ui/modules")
    public List<JsonObject> uiModules() {
        return KsmcJson.items(client.call("GET", KsmcClient.API + "/ui/modules", null, null));
    }
}
