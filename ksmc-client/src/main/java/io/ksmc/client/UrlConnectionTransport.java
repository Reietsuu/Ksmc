package io.ksmc.client;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.net.HttpURLConnection;
import java.net.ProtocolException;
import java.net.URL;
import java.util.Map;

/** Transport de Java 8 à 10. {@code PATCH}, refusé par HttpURLConnection, est posé par réflexion ; pas de WebSocket. */
final class UrlConnectionTransport implements Transport {
    private final int connectTimeoutMillis;

    UrlConnectionTransport(int connectTimeoutMillis) {
        this.connectTimeoutMillis = connectTimeoutMillis;
    }

    @Override
    public Response send(String method, String url, Map<String, String> headers, Body body, int timeoutMillis)
            throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(connectTimeoutMillis);
        c.setReadTimeout(timeoutMillis);
        c.setInstanceFollowRedirects(false);
        c.setUseCaches(false);
        setMethod(c, method);
        for (Map.Entry<String, String> h : headers.entrySet()) {
            c.setRequestProperty(h.getKey(), h.getValue());
        }
        if (body != null) {
            c.setDoOutput(true);
            if (body.length() >= 0) {
                c.setFixedLengthStreamingMode(body.length());
            } else {
                c.setChunkedStreamingMode(64 * 1024);
            }
            try (InputStream in = body.open(); OutputStream out = c.getOutputStream()) {
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                }
            }
        }
        int status = c.getResponseCode();
        InputStream in = status >= 400 ? c.getErrorStream() : c.getInputStream();
        if (in == null) {
            in = new ByteArrayInputStream(new byte[0]);
        }
        final InputStream stream = in;
        return new Response(status, c.getHeaderFields(), new java.io.FilterInputStream(stream) {
            @Override
            public void close() throws IOException {
                try {
                    super.close();
                } finally {
                    c.disconnect();
                }
            }
        });
    }

    private static void setMethod(HttpURLConnection c, String method) throws IOException {
        try {
            c.setRequestMethod(method);
        } catch (ProtocolException unsupported) {
            try {
                Field f = HttpURLConnection.class.getDeclaredField("method");
                f.setAccessible(true);
                f.set(c, method);
            } catch (ReflectiveOperationException | RuntimeException e) {
                throw new IOException(method + " non pris en charge par ce Java ; utiliser Java 11 ou plus", e);
            }
        }
    }

    @Override
    public Socket websocket(String url, Map<String, String> headers, WebSocketListener listener) {
        throw new UnsupportedOperationException("WebSocket : Java 11 ou plus requis (sinon events().stream pour les"
                + " événements, services().logs et services().command pour la console)");
    }
}
