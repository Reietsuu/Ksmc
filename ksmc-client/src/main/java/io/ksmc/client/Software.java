package io.ksmc.client;

import com.google.gson.JsonObject;
import java.util.List;

/** Définitions de logiciels serveur, JAR envoyés (résolveur {@code upload}) et forks construits (résolveur {@code git}). */
public final class Software extends Resources {

    Software(KsmcClient client) {
        super(client, "software");
    }

    /** Versions envoyées pour une définition {@code upload}. */
    @Op("GET /api/v1/software/{name}/uploads")
    public List<JsonObject> uploads(String name) {
        return KsmcJson.items(client.call("GET", path(name) + "/uploads", null, null));
    }

    /** Envoie le JAR d'une version ({@code Body.of(Paths.get("spigot-1.21.4.jar"))}). */
    @Op("PUT /api/v1/software/{name}/uploads/{version}")
    public JsonObject upload(String name, String version, Body jar) {
        return client.upload("PUT", path(name) + "/uploads/" + KsmcClient.encode(version), null,
                jar.withContentType("application/java-archive"));
    }

    @Op("DELETE /api/v1/software/{name}/uploads/{version}")
    public void deleteUpload(String name, String version) {
        client.call("DELETE", path(name) + "/uploads/" + KsmcClient.encode(version), null, null);
    }

    /** Reconstruit une version d'un fork git (branche mise à jour). */
    @Op("POST /api/v1/software/{name}/rebuild/{version}")
    public JsonObject rebuild(String name, String version) {
        return client.object("POST", path(name) + "/rebuild/" + KsmcClient.encode(version), null, null);
    }
}
