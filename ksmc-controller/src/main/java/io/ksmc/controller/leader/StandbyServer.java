package io.ksmc.controller.leader;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.function.BooleanSupplier;

/** Sondes de santé d'un controller en attente, sur le port de l'API ; remplacé par le vrai serveur à l'élection. */
public final class StandbyServer implements AutoCloseable {
    private final HttpServer server;

    /** @param ready vrai si un autre controller est actif */
    public StandbyServer(int port, BooleanSupplier ready) throws IOException {
        server = HttpServer.create(new InetSocketAddress(port), 0);
        server.createContext("/", ex -> {
            String path = ex.getRequestURI().getPath();
            boolean ok = path.equals("/healthz") || (path.equals("/readyz") && ready.getAsBoolean());
            byte[] body = (ok ? "{\"status\":\"standby\"}"
                    : "{\"code\":\"Standby\",\"message\":\"controller en attente\"}").getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "application/json");
            ex.getResponseHeaders().set("Connection", "close");
            ex.sendResponseHeaders(ok ? 200 : 503, body.length);
            ex.getResponseBody().write(body);
            ex.close();
        });
        server.start();
    }

    public int port() {
        return server.getAddress().getPort();
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
