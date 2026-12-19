package io.ksmc.client;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** Événements du cloud en temps réel. */
public final class Events {
    private static final String BASE = KsmcClient.API + "/events";
    static final long MAX_BACKOFF_MILLIS = 30_000;

    private final KsmcClient client;
    long initialBackoffMillis = 1_000;

    Events(KsmcClient client) {
        this.client = client;
    }

    /**
     * Server-Sent Events, sur toute version de Java : un fil d'exécution dédié reçoit les événements et se reconnecte après
     * une coupure en reprenant après le dernier reçu ({@code Last-Event-ID}).
     */
    @Op("GET /api/v1/events/stream")
    public Subscription stream(EventFilter filter, EventListener listener) {
        SseSubscription s = new SseSubscription(filter, listener);
        client.track(s);
        Thread t = new Thread(s, "ksmc-events");
        t.setDaemon(true);
        s.thread = t;
        t.start();
        return s;
    }

    /** WebSocket (Java 11 ou plus), sans reconnexion automatique : préférer {@link #stream} pour un flux durable. */
    @Op("GET /api/v1/events")
    public Subscription socket(EventFilter filter, final EventListener listener) {
        String url = client.url(BASE, filter.query(true));
        try {
            final boolean[] open = {true};
            final Transport.Socket[] socket = new Transport.Socket[1];
            final Subscription[] self = new Subscription[1];
            socket[0] = client.transport().websocket(url,
                    client.headers(client.token(), null, Collections.<String, String>emptyMap()),
                    new Transport.WebSocketListener() {
                        @Override
                        public void onText(String text) {
                            JsonElement e = JsonParser.parseString(text);
                            if (e.isJsonObject()) {
                                listener.onEvent(e.getAsJsonObject());
                            }
                        }

                        @Override
                        public void onClose(int code, String reason) {
                            open[0] = false;
                            if (self[0] != null) {
                                client.untrack(self[0]);
                            }
                        }

                        @Override
                        public void onError(Throwable error) {
                            listener.onError(error);
                        }
                    });
            Subscription s = new Subscription() {
                @Override
                public boolean isOpen() {
                    return open[0];
                }

                @Override
                public void close() {
                    open[0] = false;
                    client.untrack(this);
                    socket[0].close();
                }
            };
            self[0] = s;
            client.track(s);
            listener.onConnected();
            return s;
        } catch (IOException e) {
            throw KsmcClient.io("GET", BASE, e);
        }
    }

    private final class SseSubscription implements Subscription, Runnable {
        private final EventFilter filter;
        private final EventListener listener;
        private volatile boolean open = true;
        private volatile Transport.Response current;
        private volatile String lastId;
        Thread thread;

        SseSubscription(EventFilter filter, EventListener listener) {
            this.filter = filter;
            this.listener = listener;
        }

        @Override
        public boolean isOpen() {
            return open;
        }

        @Override
        public void close() {
            open = false;
            client.untrack(this);
            Transport.Response r = current;
            if (r != null) {
                try {
                    r.close();
                } catch (IOException ignored) {
                    // déjà fermé
                }
            }
            if (thread != null) {
                thread.interrupt();
            }
        }

        @Override
        public void run() {
            long backoff = initialBackoffMillis;
            while (open) {
                try {
                    Map<String, String> headers = new LinkedHashMap<String, String>();
                    headers.put("Accept", "text/event-stream");
                    if (lastId != null) {
                        headers.put("Last-Event-ID", lastId);
                    }
                    Transport.Response r = client.exchange("GET", BASE + "/stream", filter.query(lastId == null),
                            null, headers, true, 0);
                    current = r;
                    try {
                        backoff = initialBackoffMillis;
                        listener.onConnected();
                        read(r);
                    } finally {
                        current = null;
                        r.close();
                    }
                    if (open) {
                        listener.onError(new KsmcException("flux d'événements fermé par le controller"));
                    }
                } catch (KsmcApiException e) {
                    if (e.status() != 503 && e.status() != 502 && e.status() != 504) {
                        open = false;
                        client.untrack(this);
                        listener.onError(e);
                        return;
                    }
                    listener.onError(e);
                } catch (IOException | RuntimeException e) {
                    if (!open) {
                        return;
                    }
                    listener.onError(e);
                }
                try {
                    Thread.sleep(backoff);
                } catch (InterruptedException e) {
                    return;
                }
                backoff = Math.min(MAX_BACKOFF_MILLIS, backoff * 2);
            }
        }

        private void read(Transport.Response r) throws IOException {
            BufferedReader in = new BufferedReader(new InputStreamReader(r.body, StandardCharsets.UTF_8));
            StringBuilder data = new StringBuilder();
            String id = null;
            String line;
            while (open && (line = in.readLine()) != null) {
                if (line.isEmpty()) {
                    if (id != null) {
                        lastId = id;
                        id = null;
                    }
                    if (data.length() > 0) {
                        dispatch(data.toString());
                        data.setLength(0);
                    }
                } else if (line.startsWith(":")) {
                    continue;
                } else {
                    int colon = line.indexOf(':');
                    String field = colon < 0 ? line : line.substring(0, colon);
                    String value = colon < 0 ? "" : line.substring(colon + 1);
                    if (value.startsWith(" ")) {
                        value = value.substring(1);
                    }
                    if ("data".equals(field)) {
                        if (data.length() > 0) {
                            data.append('\n');
                        }
                        data.append(value);
                    } else if ("id".equals(field)) {
                        id = value;
                    }
                }
            }
        }

        private void dispatch(String data) {
            JsonElement e;
            try {
                e = JsonParser.parseString(data);
            } catch (RuntimeException bad) {
                listener.onError(new KsmcException("événement illisible : " + data, bad));
                return;
            }
            if (e.isJsonObject()) {
                JsonObject event = e.getAsJsonObject();
                try {
                    listener.onEvent(event);
                } catch (RuntimeException fromListener) {
                    listener.onError(fromListener);
                }
            }
        }
    }
}
