package io.ksmc.client;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Map;

/** Envoi HTTP : java.net.http à partir de Java 11, HttpURLConnection avant. */
interface Transport {

    /** Requête : la réponse doit être fermée par l'appelant. */
    Response send(String method, String url, Map<String, String> headers, Body body, int timeoutMillis)
            throws IOException;

    /** WebSocket ; {@code UnsupportedOperationException} si le transport n'en a pas. */
    Socket websocket(String url, Map<String, String> headers, WebSocketListener listener) throws IOException;

    /** WebSocket ouvert. */
    interface Socket extends Closeable {
        void send(String text) throws IOException;

        @Override
        void close();
    }

    interface WebSocketListener {
        void onText(String text);

        void onClose(int code, String reason);

        void onError(Throwable error);
    }

    final class Response implements Closeable {
        final int status;
        final Map<String, List<String>> headers;
        final InputStream body;

        Response(int status, Map<String, List<String>> headers, InputStream body) {
            this.status = status;
            this.headers = headers;
            this.body = body;
        }

        /** Premier en-tête de ce nom, sans tenir compte de la casse, ou {@code null}. */
        String header(String name) {
            for (Map.Entry<String, List<String>> e : headers.entrySet()) {
                if (e.getKey() != null && e.getKey().equalsIgnoreCase(name) && !e.getValue().isEmpty()) {
                    return e.getValue().get(0);
                }
            }
            return null;
        }

        @Override
        public void close() throws IOException {
            if (body != null) {
                body.close();
            }
        }
    }
}
