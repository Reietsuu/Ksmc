package io.ksmc.messaging.nats;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import io.ksmc.wire.Wire;
import io.ksmc.wire.bridge.BridgeSubjects;
import io.ksmc.wire.bridge.ServiceInfo;
import io.ksmc.wire.messaging.KeyValueApi;
import io.ksmc.wire.messaging.MessagingException;
import io.ksmc.wire.messaging.SignedValue;
import io.ksmc.wire.messaging.Subscription;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Logger;

/**
 * Bucket {@code players} signé par les proxies. Le JSON garde ses champs, pour les proxies d'avant la signature, et reçoit {@code signer}
 * (le proxy) et {@code signed} (la valeur signée, seule lue ici). La clé de chaque proxy vient du registre des services, signé par le
 * controller. Une entrée refusée compte comme absente.
 */
final class SignedPlayers {
    private static final Logger LOG = Logger.getLogger(SignedPlayers.class.getName());
    private static final String BUCKET = BridgeSubjects.PLAYERS_BUCKET;
    private static final String SIGNER = "signer";
    private static final String SIGNED = "signed";
    /** Entrée écrite par le controller ; « $ » est interdit dans un nom de service. */
    private static final String CONTROLLER = "$controller";
    /** Écart admis entre la signature et l'arrivée dans NATS ; au-delà, c'est un rejeu. */
    static final long MAX_DELAY_MILLIS = 120_000;
    private static final long PURGE_MILLIS = 60_000;

    private final NatsMessaging messaging;
    private final String self;
    /** {@code null} : lecture seule. */
    private final PrivateKey privateKey;
    private final PublicKey controllerKey;
    /** Clés des proxies. Elles restent quand le registre des services expire : le controller peut être arrêté. */
    private final Map<String, PublicKey> keys = new ConcurrentHashMap<String, PublicKey>();
    /** Proxies démarrés avant la signature : leurs entrées ne sont pas vérifiables. */
    private final Set<String> legacy = ConcurrentHashMap.newKeySet();
    /** Dernière date de signature vue, par joueur et par signataire. */
    private final Map<String, Long> latest = new ConcurrentHashMap<String, Long>();
    private final AtomicLong lastIssued = new AtomicLong();
    private final AtomicBoolean warned = new AtomicBoolean();
    private volatile long purgedAt = System.currentTimeMillis();
    private boolean started;

    /** @param publicKey clé de ce proxy, ou {@code null} (controller, serveur) */
    SignedPlayers(NatsMessaging messaging, PrivateKey privateKey, PublicKey publicKey, PublicKey controllerKey) {
        this.messaging = messaging;
        this.privateKey = privateKey;
        this.controllerKey = controllerKey;
        this.self = publicKey == null ? CONTROLLER : messaging.identity().sender.name;
        if (publicKey != null) {
            keys.put(self, publicKey);
        }
    }

    private static final class Verified {
        final KeyValueApi.Entry entry;
        /** {@code null} : entrée d'un ancien proxy, non signée. */
        final String signer;

        Verified(KeyValueApi.Entry entry, String signer) {
            this.entry = entry;
            this.signer = signer;
        }
    }

    // ---- Clés ------------------------------------------------------------------------------------

    /** Lit les clés déjà publiées, puis suit leurs changements. */
    private synchronized void start() {
        if (started) {
            return;
        }
        for (KeyValueApi.Entry e : messaging.entries(BridgeSubjects.SERVICES_BUCKET)) {
            learn(e);
        }
        messaging.keyValue(BridgeSubjects.SERVICES_BUCKET).watchWithCurrent(">", new KeyValueApi.Watcher() {
            @Override
            public void changed(KeyValueApi.Entry e) {
                learn(e);
            }
        });
        started = true;
    }

    private void learn(KeyValueApi.Entry e) {
        if (e.key.equals(self)) {
            return;
        }
        if (e.value == null) {
            // la clé reste : un proxy qui s'arrête a encore des joueurs à transférer, et sa clé disparaît avec lui
            legacy.remove(e.key);
            return;
        }
        try {
            ServiceInfo info = Wire.fromJson(e.valueAsString(), ServiceInfo.class);
            if (info == null || !"proxy".equals(info.environment)) {
                return;
            }
            if (info.playerKey != null) {
                keys.put(e.key, SignedValue.publicKey(info.playerKey));
                legacy.remove(e.key);
            } else if (!keys.containsKey(e.key)) {
                // clé déjà connue : le controller vient de redémarrer et n'a pas encore reçu de rapport
                legacy.add(e.key);
            }
        } catch (RuntimeException invalid) {
            LOG.warning("player key of " + e.key + " ignored: " + invalid.getMessage());
        }
    }

    // ---- Vérification ----------------------------------------------------------------------------

    /** @return l'entrée authentique ({@code value == null} : supprimée), ou {@code null} si elle est refusée */
    private Verified verify(NatsKeyValue.Stored stored) {
        KeyValueApi.Entry e = stored.entry;
        if (e.value == null) {
            return null; // marqueur de NATS, falsifiable
        }
        JsonObject o;
        try {
            o = Wire.fromJson(e.valueAsString(), JsonObject.class);
        } catch (JsonParseException invalid) {
            return null;
        }
        String signer = text(o, SIGNER);
        String raw = text(o, SIGNED);
        if (raw == null) {
            String proxy = text(o, "proxy");
            return proxy != null && legacy.contains(proxy) ? new Verified(e, null) : refuse(e.key, "unsigned");
        }
        PublicKey key = signer == null ? null : CONTROLLER.equals(signer) ? controllerKey : keys.get(signer);
        SignedValue v = key == null ? null : SignedValue.open(key, BUCKET, e.key, raw);
        if (v == null) {
            return refuse(e.key, "forged, or signed by an unknown proxy");
        }
        if (Math.abs(stored.created - v.issuedAt) > MAX_DELAY_MILLIS) {
            return refuse(e.key, "signed " + (stored.created - v.issuedAt) / 1000 + " s before it was stored (replay, or clocks out of sync)");
        }
        if (v.payload != null && !CONTROLLER.equals(signer)
                && !signer.equals(text(Wire.fromJson(v.payload, JsonObject.class), "proxy"))) {
            return refuse(e.key, signer + " signed for another proxy");
        }
        Long newest = latest.merge(e.key + " " + signer, v.issuedAt, Math::max);
        purge();
        if (v.issuedAt < newest) {
            return refuse(e.key, "replayed");
        }
        return new Verified(new KeyValueApi.Entry(e.key, v.payload == null ? null : v.payload.getBytes(NatsMessaging.UTF8), e.revision),
                signer);
    }

    private static String text(JsonObject o, String field) {
        JsonElement v = o == null ? null : o.get(field);
        return v == null || !v.isJsonPrimitive() ? null : v.getAsString();
    }

    private Verified refuse(String player, String reason) {
        // une seule fois : un plugin malveillant ne doit pas remplir le journal
        if (warned.compareAndSet(false, true)) {
            LOG.warning("player entry ignored for " + player + ": " + reason);
        }
        return null;
    }

    private void purge() {
        long now = System.currentTimeMillis();
        if (now - purgedAt < PURGE_MILLIS) {
            return;
        }
        purgedAt = now;
        for (Iterator<Long> it = latest.values().iterator(); it.hasNext();) {
            if (it.next() < now - 3 * MAX_DELAY_MILLIS) {
                it.remove();
            }
        }
    }

    List<KeyValueApi.Entry> entries(NatsKeyValue raw) {
        start();
        List<KeyValueApi.Entry> out = new ArrayList<KeyValueApi.Entry>();
        for (NatsKeyValue.Stored s : raw.stored()) {
            Verified v = verify(s);
            if (v != null && v.entry.value != null) {
                out.add(v.entry);
            }
        }
        return out;
    }

    KeyValueApi bucket(NatsKeyValue raw) {
        start();
        return new Bucket(raw);
    }

    private final class Bucket implements KeyValueApi {
        private final NatsKeyValue raw;

        Bucket(NatsKeyValue raw) {
            this.raw = raw;
        }

        /** @param payload {@code null} : suppression ; un ancien proxy y lit une session que personne ne tient */
        private byte[] sign(String key, String payload) {
            JsonObject o;
            if (payload != null) {
                o = Wire.fromJson(payload, JsonObject.class);
            } else {
                o = new JsonObject();
                o.addProperty("uuid", key);
                o.addProperty("name", "");
                o.addProperty("proxy", "");
            }
            long now = lastIssued.updateAndGet(last -> Math.max(System.currentTimeMillis(), last + 1));
            o.addProperty(SIGNER, self);
            o.addProperty(SIGNED, SignedValue.sign(privateKey, BUCKET, key, payload, now));
            return Wire.toJson(o).getBytes(NatsMessaging.UTF8);
        }

        private byte[] value(String key, byte[] value) {
            return privateKey == null ? value : sign(key, new String(value, NatsMessaging.UTF8));
        }

        @Override
        public Entry get(String key) {
            NatsKeyValue.Stored s = raw.getStored(key);
            Verified v = s == null ? null : verify(s);
            return v == null || v.entry.value == null ? null : v.entry;
        }

        @Override
        public long put(String key, byte[] value) {
            return raw.put(key, value(key, value));
        }

        @Override
        public long update(String key, byte[] value, long expectedRevision) {
            long expected = expectedRevision;
            if (expected == 0) {
                // absente pour l'appelant : supprimée, ou refusée et donc remplaçable
                NatsKeyValue.Stored s = raw.getStored(key);
                Verified v = s == null ? null : verify(s);
                if (v != null && v.entry.value != null) {
                    throw new MessagingException("Conflict", key + ": entry exists");
                }
                expected = s == null ? 0 : s.entry.revision;
            }
            return raw.update(key, value(key, value), expected);
        }

        @Override
        public void delete(String key) {
            if (privateKey == null) {
                raw.delete(key);
            } else {
                raw.put(key, sign(key, null));
            }
        }

        private NatsKeyValue.StoredWatcher filter(final Watcher watcher) {
            // joueurs tenus par un ancien proxy : lui seul supprime encore avec le marqueur de NATS
            final Set<String> unsigned = ConcurrentHashMap.newKeySet();
            return new NatsKeyValue.StoredWatcher() {
                @Override
                public void changed(NatsKeyValue.Stored s) {
                    if (s.entry.value == null) {
                        if (unsigned.remove(s.entry.key)) {
                            watcher.changed(s.entry);
                        }
                        return;
                    }
                    Verified v = verify(s);
                    if (v == null) {
                        return;
                    }
                    if (v.signer == null) {
                        unsigned.add(s.entry.key);
                    } else {
                        unsigned.remove(s.entry.key);
                    }
                    watcher.changed(v.entry);
                }
            };
        }

        @Override
        public Subscription watch(String keyPattern, Watcher watcher) {
            return raw.watchStored(keyPattern, filter(watcher), false);
        }

        @Override
        public Subscription watchWithCurrent(String keyPattern, Watcher watcher) {
            return raw.watchStored(keyPattern, filter(watcher), true);
        }
    }
}
