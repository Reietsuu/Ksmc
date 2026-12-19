package io.ksmc.client;

import com.google.gson.JsonObject;
import java.io.InputStream;

/** Sauvegardes du réseau entier (templates, données, comptes). */
public final class Backups {
    private static final String BASE = KsmcClient.API + "/backups";
    private final KsmcClient client;

    Backups(KsmcClient client) {
        this.client = client;
    }

    /** Sauvegardes et opération en cours. */
    @Op("GET /api/v1/backups")
    public JsonObject list() {
        return client.object("GET", BASE, null, null);
    }

    /** Sauvegarde maintenant (asynchrone : suivre avec {@link #list}). */
    @Op("POST /api/v1/backups")
    public JsonObject create() {
        return client.object("POST", BASE, null, null);
    }

    /** Archive ZIP ; flux à fermer. */
    @Op("GET /api/v1/backups/{id}")
    public InputStream download(String id) {
        return client.download(path(id), null);
    }

    @Op("DELETE /api/v1/backups/{id}")
    public void delete(String id) {
        client.call("DELETE", path(id), null, null);
    }

    /** Restaure : remplace templates, données et comptes par ceux de la sauvegarde. */
    @Op("POST /api/v1/backups/{id}/restore")
    public JsonObject restore(String id) {
        return client.object("POST", path(id) + "/restore", null, null);
    }

    /** Ajoute une archive téléchargée auparavant (autre cluster, copie hors ligne). */
    @Op("POST /api/v1/backups/upload")
    public JsonObject upload(Body zip) {
        return client.upload("POST", BASE + "/upload", null, zip.withContentType("application/zip"));
    }

    private static String path(String id) {
        return BASE + "/" + KsmcClient.encode(id);
    }
}
