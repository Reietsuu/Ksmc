package io.ksmc.client;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.io.InputStream;

/**
 * Templates et leurs fichiers. Les fichiers sont ceux du stockage du controller (templates {@code storage}) et se désignent
 * par le chemin de stockage du template ({@code spec.storage.path}, par exemple {@code lobby/default}), pas par son nom.
 */
public final class Templates extends Resources {

    Templates(KsmcClient client) {
        super(client, "templates");
    }

    /** Liste des fichiers d'un template. */
    @Op("GET /api/v1/templates/{template}/files")
    public JsonObject files(String storagePath) {
        return client.object("GET", store(storagePath) + "/files", null, null);
    }

    /** Contenu d'un fichier ({@code plugins/config.yml}) ; flux à fermer. */
    @Op("GET /api/v1/templates/{template}/files/{file}")
    public InputStream openFile(String storagePath, String file) {
        return client.download(filePath(storagePath, file), null);
    }

    /** Contenu d'un fichier, en entier. */
    public byte[] readFile(String storagePath, String file) {
        try (InputStream in = openFile(storagePath, file)) {
            return KsmcClient.readAll(in);
        } catch (IOException e) {
            throw KsmcClient.io("GET", filePath(storagePath, file), e);
        }
    }

    /** Écrit (crée ou remplace) un fichier ; les dossiers sont créés. */
    @Op("PUT /api/v1/templates/{template}/files/{file}")
    public JsonObject writeFile(String storagePath, String file, Body content) {
        return client.upload("PUT", filePath(storagePath, file), null, content);
    }

    /** Renomme ou déplace un fichier dans le template. */
    @Op("PATCH /api/v1/templates/{template}/files/{file}")
    public JsonObject renameFile(String storagePath, String file, String newPath) {
        JsonObject body = new JsonObject();
        body.addProperty("path", newPath);
        return client.object("PATCH", filePath(storagePath, file), null, body);
    }

    /** Supprime un fichier ou un dossier. */
    @Op("DELETE /api/v1/templates/{template}/files/{file}")
    public void deleteFile(String storagePath, String file) {
        client.call("DELETE", filePath(storagePath, file), null, null);
    }

    /** Template entier en ZIP ; flux à fermer. */
    @Op("GET /api/v1/templates/{template}/archive")
    public InputStream downloadArchive(String storagePath) {
        return client.download(store(storagePath) + "/archive", null);
    }

    /**
     * Envoie un ZIP ou un tar.gz : remplace le contenu, ou le complète si {@code merge}. Réponse : nombre de fichiers.
     */
    @Op("PUT /api/v1/templates/{template}/archive")
    public JsonObject uploadArchive(String storagePath, Body archive, boolean merge) {
        return client.upload("PUT", store(storagePath) + "/archive", KsmcClient.query("mode", merge ? "merge" : null),
                archive);
    }

    private String filePath(String storagePath, String file) {
        return store(storagePath) + "/files/" + KsmcClient.encodePath(file);
    }

    /** Chemin de stockage : {@code /} gardés, segments encodés. */
    private String store(String storagePath) {
        return base + "/" + KsmcClient.encodePath(storagePath);
    }
}
