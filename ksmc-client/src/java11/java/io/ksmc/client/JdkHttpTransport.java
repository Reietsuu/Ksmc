package io.ksmc.client;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;

/** Transport à partir de Java 11 : java.net.http (toutes les méthodes, WebSocket). Chargé par réflexion. */
final class JdkHttpTransport implements Transport {
    /** En-têtes que HttpClient pose lui-même et refuse qu'on fixe. */
    private static final Set<String> RESTRICTED = Set.of("connection", "content-length", "host", "expect", "upgrade");

    private final HttpClient http;

    JdkHttpTransport(int connectTimeoutMillis) {
        http = HttpClient.newBuilder().connectTimeout(Duration.ofMillis(connectTimeoutMillis))
                .followRedirects(HttpClient.Redirect.NEVER).build();
    }

    @Override
    public Response send(String method, String url, Map<String, String> headers, Body body, int timeoutMillis)
            throws IOException {
        HttpRequest.BodyPublisher publisher;
        if (body == null) {
            publisher = HttpRequest.BodyPublishers.noBody();
        } else {
            java.util.function.Supplier<InputStream> open = () -> {
                try {
                    return body.open();
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            };
            publisher = body.length() >= 0
                    ? HttpRequest.BodyPublishers.fromPublisher(HttpRequest.BodyPublishers.ofInputStream(open), body.length())
                    : HttpRequest.BodyPublishers.ofInputStream(open);
        }
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url)).method(method, publisher);
        if (timeoutMillis > 0) {
            b.timeout(Duration.ofMillis(timeoutMillis));
        }
        headers.forEach((k, v) -> {
            if (!RESTRICTED.contains(k.toLowerCase(java.util.Locale.ROOT))) {
                b.header(k, v);
            }
        });
        try {
            HttpResponse<InputStream> r = http.send(b.build(), HttpResponse.BodyHandlers.ofInputStream());
            return new Response(r.statusCode(), r.headers().map(), r.body());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("requête interrompue", e);
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
    }

    @Override
    public Transport.Socket websocket(String url, Map<String, String> headers, WebSocketListener listener) throws IOException {
        WebSocket.Builder b = http.newWebSocketBuilder();
        headers.forEach((k, v) -> {
            if (!RESTRICTED.contains(k.toLowerCase(java.util.Locale.ROOT))) {
                b.header(k, v);
            }
        });
        WebSocket.Listener l = new WebSocket.Listener() {
            private final StringBuilder partial = new StringBuilder();

            @Override
            public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
                partial.append(data);
                if (last) {
                    String text = partial.toString();
                    partial.setLength(0);
                    listener.onText(text);
                }
                ws.request(1);
                return null;
            }

            @Override
            public CompletionStage<?> onClose(WebSocket ws, int code, String reason) {
                listener.onClose(code, reason);
                return null;
            }

            @Override
            public void onError(WebSocket ws, Throwable error) {
                listener.onError(error);
            }
        };
        WebSocket ws;
        try {
            ws = b.buildAsync(URI.create(url.replaceFirst("^http", "ws")), l).get(30, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("connexion WebSocket interrompue", e);
        } catch (Exception e) {
            Throwable cause = e instanceof java.util.concurrent.ExecutionException || e instanceof CompletionException
                    ? e.getCause() : e;
            throw new IOException("connexion WebSocket impossible : " + cause, cause);
        }
        return new Socket(ws);
    }

    /** WebSocket ouvert. */
    static final class Socket implements Transport.Socket {
        private final WebSocket ws;

        Socket(WebSocket ws) {
            this.ws = ws;
        }

        @Override
        public void send(String text) throws IOException {
            try {
                ws.sendText(text, true).join();
            } catch (CompletionException e) {
                throw new IOException("envoi WebSocket impossible", e.getCause());
            }
        }

        @Override
        public void close() {
            if (ws.isOutputClosed()) {
                ws.abort();
                return;
            }
            ws.sendClose(WebSocket.NORMAL_CLOSURE, "").orTimeout(2, TimeUnit.SECONDS)
                    .whenComplete((w, e) -> ws.abort());
        }
    }
}
