package io.ksmc.messaging.nats;

import io.ksmc.wire.messaging.KeyValueApi;
import io.ksmc.wire.messaging.MessagingException;
import io.ksmc.wire.messaging.Subscription;
import io.nats.client.JetStreamApiException;
import io.nats.client.KeyValue;
import io.nats.client.api.KeyValueEntry;
import io.nats.client.api.KeyValueOperation;
import io.nats.client.api.KeyValueWatchOption;
import io.nats.client.api.KeyValueWatcher;
import io.nats.client.impl.NatsKeyValueWatchSubscription;
import java.io.IOException;

/** {@link KeyValueApi} sur un bucket NATS KV. */
final class NatsKeyValue implements KeyValueApi {
    /** Entrée et date de son arrivée dans NATS (epoch ms). */
    static final class Stored {
        final Entry entry;
        final long created;

        Stored(KeyValueEntry e) {
            boolean deleted = e.getOperation() != KeyValueOperation.PUT;
            this.entry = new Entry(e.getKey(), deleted ? null : e.getValue(), e.getRevision());
            this.created = e.getCreated().toInstant().toEpochMilli();
        }
    }

    interface StoredWatcher {
        void changed(Stored entry);
    }

    private final KeyValue kv;

    NatsKeyValue(KeyValue kv) {
        this.kv = kv;
    }

    @Override
    public Entry get(String key) {
        Stored s = getStored(key);
        return s == null ? null : s.entry;
    }

    Stored getStored(String key) {
        try {
            KeyValueEntry e = kv.get(key);
            return e == null || e.getOperation() != KeyValueOperation.PUT ? null : new Stored(e);
        } catch (IOException | JetStreamApiException e) {
            throw new MessagingException("Unavailable", e.getMessage(), e);
        }
    }

    @Override
    public long put(String key, byte[] value) {
        try {
            return kv.put(key, value);
        } catch (IOException | JetStreamApiException e) {
            throw new MessagingException("Unavailable", e.getMessage(), e);
        }
    }

    @Override
    public long update(String key, byte[] value, long expectedRevision) {
        try {
            return expectedRevision == 0 ? kv.create(key, value) : kv.update(key, value, expectedRevision);
        } catch (JetStreamApiException e) {
            // 10071 : wrong last sequence (révision différente)
            throw new MessagingException("Conflict", key + ": " + e.getMessage(), e);
        } catch (IOException e) {
            throw new MessagingException("Unavailable", e.getMessage(), e);
        }
    }

    @Override
    public void delete(String key) {
        try {
            kv.delete(key);
        } catch (IOException | JetStreamApiException e) {
            throw new MessagingException("Unavailable", e.getMessage(), e);
        }
    }

    @Override
    public Subscription watch(String keyPattern, final Watcher watcher) {
        return watchStored(keyPattern, entries(watcher), false);
    }

    @Override
    public Subscription watchWithCurrent(String keyPattern, final Watcher watcher) {
        return watchStored(keyPattern, entries(watcher), true);
    }

    private static StoredWatcher entries(final Watcher watcher) {
        return new StoredWatcher() {
            @Override
            public void changed(Stored s) {
                watcher.changed(s.entry);
            }
        };
    }

    Subscription watchStored(String keyPattern, final StoredWatcher watcher, boolean current) {
        // Sans option : dernière valeur de chaque clé, puis tous les changements (suppressions comprises).
        KeyValueWatchOption[] options = current ? new KeyValueWatchOption[0]
                : new KeyValueWatchOption[] {KeyValueWatchOption.UPDATES_ONLY};
        try {
            final NatsKeyValueWatchSubscription sub = kv.watch(keyPattern, new KeyValueWatcher() {
                @Override
                public void watch(KeyValueEntry e) {
                    watcher.changed(new Stored(e));
                }

                @Override
                public void endOfData() {
                    // fin de l'état initial : rien de particulier
                }
            }, options);
            return () -> {
                try {
                    sub.unsubscribe();
                } catch (Exception ignored) {
                    // déjà fermé
                }
            };
        } catch (IOException | JetStreamApiException | InterruptedException e) {
            throw new MessagingException("Unavailable", e.getMessage(), e);
        }
    }

    /** Valeurs actuelles de toutes les clés : une surveillance arrêtée à la fin de l'état initial. */
    java.util.List<Entry> entries() {
        java.util.List<Entry> out = new java.util.ArrayList<Entry>();
        for (Stored s : stored()) {
            out.add(s.entry);
        }
        return out;
    }

    java.util.List<Stored> stored() {
        final java.util.List<Stored> out = java.util.Collections.synchronizedList(new java.util.ArrayList<Stored>());
        final java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        try {
            NatsKeyValueWatchSubscription sub = kv.watch(">", new KeyValueWatcher() {
                @Override
                public void watch(KeyValueEntry e) {
                    out.add(new Stored(e));
                }

                @Override
                public void endOfData() {
                    done.countDown();
                }
            }, KeyValueWatchOption.IGNORE_DELETE);
            try {
                if (!done.await(10, java.util.concurrent.TimeUnit.SECONDS)) {
                    throw new MessagingException("Unavailable", "lecture du bucket trop longue");
                }
            } finally {
                sub.unsubscribe();
            }
        } catch (IOException | JetStreamApiException e) {
            throw new MessagingException("Unavailable", e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new MessagingException("Unavailable", "interrompu", e);
        }
        // Une clé modifiée pendant la lecture peut apparaître deux fois : la dernière valeur compte.
        java.util.Map<String, Stored> last = new java.util.LinkedHashMap<String, Stored>();
        for (Stored s : out.toArray(new Stored[0])) {
            last.put(s.entry.key, s);
        }
        return new java.util.ArrayList<Stored>(last.values());
    }
}
