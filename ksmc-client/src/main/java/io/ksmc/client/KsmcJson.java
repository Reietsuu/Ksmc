package io.ksmc.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import java.util.ArrayList;
import java.util.List;

/** Lecture des champs courants des ressources ({@code metadata}, {@code spec}, {@code status}). */
public final class KsmcJson {
    private KsmcJson() {
    }

    /** {@code metadata.name}, ou {@code null}. */
    public static String name(JsonObject resource) {
        return string(resource, "metadata", "name");
    }

    /** {@code metadata.resourceVersion} (valeur de {@code If-Match}), ou {@code null}. */
    public static String resourceVersion(JsonObject resource) {
        return string(resource, "metadata", "resourceVersion");
    }

    /** {@code status.phase} d'un service ({@code Running}, {@code Stopped}...), ou {@code null}. */
    public static String phase(JsonObject resource) {
        return string(resource, "status", "phase");
    }

    /** Objet {@code spec} (vide s'il manque). */
    public static JsonObject spec(JsonObject resource) {
        return object(resource, "spec");
    }

    /** Objet {@code status} (vide s'il manque). */
    public static JsonObject status(JsonObject resource) {
        return object(resource, "status");
    }

    /** Texte au bout d'un chemin de champs, ou {@code null}. */
    public static String string(JsonObject root, String... path) {
        JsonElement e = at(root, path);
        return e != null && e.isJsonPrimitive() ? e.getAsString() : null;
    }

    /** Élément au bout d'un chemin de champs, ou {@code null}. */
    public static JsonElement at(JsonObject root, String... path) {
        JsonElement e = root;
        for (String p : path) {
            if (e == null || !e.isJsonObject()) {
                return null;
            }
            e = e.getAsJsonObject().get(p);
        }
        return e == null || e.isJsonNull() ? null : e;
    }

    static JsonObject object(JsonObject root, String field) {
        JsonElement e = root == null ? null : root.get(field);
        return e != null && e.isJsonObject() ? e.getAsJsonObject() : new JsonObject();
    }

    /** Éléments d'une réponse : tableau, ou objet avec un tableau {@code items}. */
    static List<JsonObject> items(JsonElement response) {
        JsonElement arr = response;
        if (response != null && response.isJsonObject()) {
            arr = response.getAsJsonObject().get("items");
        }
        List<JsonObject> out = new ArrayList<JsonObject>();
        if (arr != null && arr.isJsonArray()) {
            for (JsonElement e : arr.getAsJsonArray()) {
                if (e.isJsonObject()) {
                    out.add(e.getAsJsonObject());
                }
            }
        }
        return out;
    }

    /**
     * Lecture d'un texte JSON avec l'API de Gson 2.2.4 (Spigot 1.8.8 fournit cette version et elle passe avant celle du
     * plugin) : pas de {@code JsonParser.parseString}, apparu en 2.8.6.
     */
    @SuppressWarnings("deprecation")
    static JsonElement parse(String text) {
        return new JsonParser().parse(text);
    }

    static JsonArray strings(Iterable<String> values) {
        JsonArray a = new JsonArray();
        for (String v : values) {
            a.add(new JsonPrimitive(v));
        }
        return a;
    }
}
