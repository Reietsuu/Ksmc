package io.ksmc.client;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;

/** Services (instances de serveurs et de proxies). */
public final class Services extends Resources {

    Services(KsmcClient client) {
        super(client, "services");
    }

    /** Démarre un service statique arrêté. */
    @Op("POST /api/v1/services/{name}/start")
    public JsonObject start(String name) {
        return client.object("POST", path(name) + "/start", null, null);
    }

    @Op("POST /api/v1/services/{name}/stop")
    public JsonObject stop(String name) {
        return client.object("POST", path(name) + "/stop", null, null);
    }

    @Op("POST /api/v1/services/{name}/restart")
    public JsonObject restart(String name) {
        return client.object("POST", path(name) + "/restart", null, null);
    }

    /** Envoie une commande à la console du service ({@code say Bonjour}, {@code op Notch}...). */
    @Op("POST /api/v1/services/{name}/command")
    public JsonObject command(String name, String command) {
        JsonObject body = new JsonObject();
        body.addProperty("command", command);
        return client.object("POST", path(name) + "/command", null, body);
    }

    /** Copie le dossier du service dans un template. */
    @Op("POST /api/v1/services/{name}/deploy")
    public JsonObject deploy(String name, String template) {
        JsonObject body = new JsonObject();
        body.addProperty("template", template);
        return client.object("POST", path(name) + "/deploy", null, body);
    }

    /** Logs récents (texte). */
    public String logs(String name) {
        return logs(name, null, false);
    }

    /** {@code lines} dernières lignes ({@code null} : défaut du controller) ; {@code previous} : démarrage précédent. */
    @Op("GET /api/v1/services/{name}/logs")
    public String logs(String name, Integer lines, boolean previous) {
        return client.text("GET", path(name) + "/logs",
                KsmcClient.query("lines", lines, "previous", previous ? "true" : null));
    }

    /** Extrait conservé du dernier échec ({@code service}, {@code reason}, lignes). */
    @Op("GET /api/v1/services/{name}/lastlog")
    public JsonObject lastLog(String name) {
        return client.object("GET", path(name) + "/lastlog", null, null);
    }

    /**
     * Console en direct (Java 11 ou plus) : les {@code lines} dernières lignes puis le direct ; {@link Console#send}
     * envoie une commande. À fermer.
     */
    @Op("GET /api/v1/services/{name}/console")
    public Console console(String name, int lines, final ConsoleListener listener) {
        String url = client.url(path(name) + "/console", KsmcClient.query("lines", lines));
        try {
            final Console[] holder = new Console[1];
            Transport.Socket socket = client.transport().websocket(url, client.headers(client.token(), null,
                    java.util.Collections.<String, String>emptyMap()), new Transport.WebSocketListener() {
                        @Override
                        public void onText(String text) {
                            JsonObject m;
                            try {
                                m = JsonParser.parseString(text).getAsJsonObject();
                            } catch (RuntimeException e) {
                                listener.onLine(text);
                                return;
                            }
                            String type = KsmcJson.string(m, "type");
                            if ("log".equals(type)) {
                                listener.onLine(KsmcJson.string(m, "line"));
                            } else {
                                listener.onMessage(m);
                            }
                        }

                        @Override
                        public void onClose(int code, String reason) {
                            if (holder[0] != null) {
                                client.untrack(holder[0]);
                            }
                            listener.onClose(code, reason);
                        }

                        @Override
                        public void onError(Throwable error) {
                            listener.onError(error);
                        }
                    });
            Console console = new Console(client, socket);
            holder[0] = console;
            client.track(console);
            return console;
        } catch (IOException e) {
            throw KsmcClient.io("GET", path(name) + "/console", e);
        }
    }

    // ---- Sauvegardes d'un service statique ------------------------------------------------------

    /** Sauvegardes du service et opération en cours. */
    @Op("GET /api/v1/services/{name}/backups")
    public JsonObject backups(String name) {
        return client.object("GET", path(name) + "/backups", null, null);
    }

    /** Sauvegarde maintenant (asynchrone). */
    @Op("POST /api/v1/services/{name}/backups")
    public JsonObject backup(String name) {
        return client.object("POST", path(name) + "/backups", null, null);
    }

    /** Archive ZIP d'une sauvegarde ; flux à fermer. */
    @Op("GET /api/v1/services/{name}/backups/{id}")
    public InputStream downloadBackup(String name, String id) {
        return client.download(path(name) + "/backups/" + KsmcClient.encode(id), null);
    }

    @Op("DELETE /api/v1/services/{name}/backups/{id}")
    public void deleteBackup(String name, String id) {
        client.call("DELETE", path(name) + "/backups/" + KsmcClient.encode(id), null, null);
    }

    /** Restaure une sauvegarde : le service redémarre avec. */
    @Op("POST /api/v1/services/{name}/backups/{id}/restore")
    public JsonObject restoreBackup(String name, String id) {
        return client.object("POST", path(name) + "/backups/" + KsmcClient.encode(id) + "/restore", null, null);
    }

    // ---- Snapshots CSI --------------------------------------------------------------------------

    @Op("GET /api/v1/services/{name}/snapshots")
    public JsonObject snapshots(String name) {
        return client.object("GET", path(name) + "/snapshots", null, null);
    }

    /** Prend un snapshot maintenant (asynchrone). */
    @Op("POST /api/v1/services/{name}/snapshots")
    public JsonObject snapshot(String name) {
        return client.object("POST", path(name) + "/snapshots", null, null);
    }

    @Op("DELETE /api/v1/services/{name}/snapshots/{snapshot}")
    public void deleteSnapshot(String name, String snapshot) {
        client.call("DELETE", path(name) + "/snapshots/" + KsmcClient.encode(snapshot), null, null);
    }

    /** Restaure un snapshot : le service s'arrête, son volume est remplacé, puis il redémarre. */
    @Op("POST /api/v1/services/{name}/snapshots/{snapshot}/restore")
    public JsonObject restoreSnapshot(String name, String snapshot) {
        return client.object("POST", path(name) + "/snapshots/" + KsmcClient.encode(snapshot) + "/restore", null,
                null);
    }
}
