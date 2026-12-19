package io.ksmc.client;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Ressources Kubernetes exposées par l'API (services, tasks, templates, groupes, modules, logiciels) : même forme que pour
 * {@code kubectl} ({@code metadata}, {@code spec}, {@code status}).
 */
public class Resources {
    final KsmcClient client;
    final String kind;
    final String base;

    Resources(KsmcClient client, String kind) {
        this.client = client;
        this.kind = kind;
        this.base = KsmcClient.API + "/" + kind;
    }

    /** Chemin de l'API, par exemple {@code services}. */
    public String kind() {
        return kind;
    }

    /** Première page (taille par défaut du controller). */
    public Page list() {
        return list(ListOptions.create());
    }

    @Op({"GET /api/v1/services", "GET /api/v1/tasks", "GET /api/v1/templates", "GET /api/v1/groups",
        "GET /api/v1/modules", "GET /api/v1/software"})
    public Page list(ListOptions options) {
        JsonElement r = client.call("GET", base, options.query(), null);
        String next = r.isJsonObject() ? KsmcJson.string(r.getAsJsonObject(), "continue") : null;
        return new Page(KsmcJson.items(r), next == null || next.isEmpty() ? null : next);
    }

    /** Toutes les pages. */
    public List<JsonObject> listAll() {
        return listAll(ListOptions.create());
    }

    /** Toutes les pages, avec ces filtres. */
    public List<JsonObject> listAll(ListOptions options) {
        List<JsonObject> all = new ArrayList<JsonObject>();
        ListOptions o = options.copy();
        while (true) {
            Page p = list(o);
            all.addAll(p.items());
            if (!p.hasMore()) {
                return all;
            }
            o.continueFrom(p.continueToken());
        }
    }

    @Op({"GET /api/v1/services/{name}", "GET /api/v1/tasks/{name}", "GET /api/v1/templates/{name}",
        "GET /api/v1/groups/{name}", "GET /api/v1/modules/{name}", "GET /api/v1/software/{name}"})
    public JsonObject get(String name) {
        return client.object("GET", path(name), null, null);
    }

    /** La ressource existe-t-elle ? */
    public boolean exists(String name) {
        try {
            get(name);
            return true;
        } catch (KsmcApiException e) {
            if (e.status() == 404) {
                return false;
            }
            throw e;
        }
    }

    /** Crée la ressource ({@code metadata.name} et {@code spec} au minimum) ; renvoie la ressource créée. */
    @Op({"POST /api/v1/services", "POST /api/v1/tasks", "POST /api/v1/templates", "POST /api/v1/groups",
        "POST /api/v1/modules", "POST /api/v1/software"})
    public JsonObject create(JsonObject resource) {
        return client.object("POST", base, null, resource);
    }

    /** Remplace {@code spec}, étiquettes et annotations. */
    public JsonObject replace(String name, JsonObject resource) {
        return replace(name, resource, null);
    }

    /**
     * Remplace seulement si la ressource n'a pas changé depuis la lecture : {@code ifMatch} est son
     * {@link KsmcJson#resourceVersion}. Sinon {@link KsmcApiException} 409 {@code Conflict}.
     */
    @Op({"PUT /api/v1/services/{name}", "PUT /api/v1/tasks/{name}", "PUT /api/v1/templates/{name}",
        "PUT /api/v1/groups/{name}", "PUT /api/v1/modules/{name}", "PUT /api/v1/software/{name}"})
    public JsonObject replace(String name, JsonObject resource, String ifMatch) {
        return client.withHeaders("PUT", path(name), resource, ifMatch(ifMatch));
    }

    /** Modifie quelques champs (JSON merge patch) : {@code {"spec": {"minServices": 2}}}. */
    public JsonObject patch(String name, JsonObject changes) {
        return patch(name, changes, null);
    }

    /** Comme {@link #patch(String, JsonObject)}, seulement si la ressource n'a pas changé ({@code ifMatch}). */
    @Op({"PATCH /api/v1/services/{name}", "PATCH /api/v1/tasks/{name}", "PATCH /api/v1/templates/{name}",
        "PATCH /api/v1/groups/{name}", "PATCH /api/v1/modules/{name}", "PATCH /api/v1/software/{name}"})
    public JsonObject patch(String name, JsonObject changes, String ifMatch) {
        return client.withHeaders("PATCH", path(name), changes, ifMatch(ifMatch));
    }

    @Op({"DELETE /api/v1/services/{name}", "DELETE /api/v1/tasks/{name}", "DELETE /api/v1/templates/{name}",
        "DELETE /api/v1/groups/{name}", "DELETE /api/v1/modules/{name}", "DELETE /api/v1/software/{name}"})
    public void delete(String name) {
        client.call("DELETE", path(name), null, null);
    }

    String path(String name) {
        return base + "/" + KsmcClient.encode(name);
    }

    private static Map<String, String> ifMatch(String version) {
        return version == null ? Collections.<String, String>emptyMap()
                : Collections.singletonMap("If-Match", "\"" + version + "\"");
    }
}
