package io.ksmc.messaging.nats;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import io.ksmc.wire.Wire;
import io.ksmc.wire.messaging.KeyValueApi;
import io.ksmc.wire.messaging.SignedValue;
import io.ksmc.wire.messaging.Subscription;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Signature des événements cloud et du bucket {@code services}. Les droits NATS ne suffisent pas : un service peut y faire
 * écrire le serveur NATS à sa place (relais JetStream). Le controller signe, tous les lecteurs vérifient.
 */
final class Signatures {
    /** En-tête d'un événement : {@code <signature>.<date>}. Le contenu reste lisible par un ancien bridge. */
    static final String EVENT_HEADER = "Ksmc-Signature";
    /** Écart admis entre la signature d'un événement et son arrivée dans le stream ; au-delà, c'est un rejeu. */
    static final long MAX_EVENT_DELAY_MILLIS = 120_000;
    /** Domaine de signature des événements : « $ » est interdit dans un nom de bucket. */
    private static final String EVENTS = "$events";
    private static final String SIGNED = "signed";

    /** {@code null} côté service : vérification seule. */
    private final PrivateKey privateKey;
    private final PublicKey publicKey;
    private final AtomicLong lastIssued = new AtomicLong();
    /** Entrées de {@code services} écrites et non supprimées par ce processus. */
    private final Set<String> written = ConcurrentHashMap.newKeySet();

    Signatures(PrivateKey privateKey, PublicKey publicKey) {
        this.privateKey = privateKey;
        this.publicKey = publicKey;
    }

    boolean canSign() {
        return privateKey != null;
    }

    /** Date strictement croissante dans ce processus, et supérieure à {@code floor}. */
    private long issue(long floor) {
        return lastIssued.updateAndGet(last -> Math.max(System.currentTimeMillis(), Math.max(last, floor) + 1));
    }

    // ---- Événements ------------------------------------------------------------------------------

    String signEvent(String type, String json) {
        return signEvent(type, json, issue(0));
    }

    String signEvent(String type, String json, long issuedAt) {
        String signed = SignedValue.sign(privateKey, EVENTS, type, json, issuedAt);
        return signed.substring(0, signed.length() - json.length() - 1);
    }

    /** Vérificateur d'un abonnement : retient les événements récents pour écarter les copies. */
    final class EventVerifier {
        private final Map<String, Long> seen = new LinkedHashMap<String, Long>();

        /**
         * @param stored arrivée dans le stream (epoch ms)
         * @return motif du refus, ou {@code null} si l'événement est authentique et nouveau
         */
        synchronized String reject(String type, String header, String json, String id, long stored) {
            SignedValue v = header == null ? null : SignedValue.open(publicKey, EVENTS, type, header + "." + json);
            if (v == null) {
                return "unsigned or forged";
            }
            if (Math.abs(stored - v.issuedAt) > MAX_EVENT_DELAY_MILLIS) {
                return "signed " + (stored - v.issuedAt) / 1000 + " s before it was stored (replay, or clocks out of sync)";
            }
            // Une copie n'est acceptable que dans le délai ci-dessus : au-delà du double, inutile de la retenir.
            for (Iterator<Long> it = seen.values().iterator(); it.hasNext() && it.next() < stored - 2 * MAX_EVENT_DELAY_MILLIS;) {
                it.remove();
            }
            return seen.putIfAbsent(v.issuedAt + " " + id, stored) == null ? null : "replayed";
        }
    }

    // ---- Bucket « services » ---------------------------------------------------------------------

    /** Valeur vérifiée, ou {@code null} si l'entrée n'a pas été signée par le controller sous cette clé. */
    private SignedValue open(KeyValueApi.Entry e, String bucket) {
        if (e == null || e.value == null) {
            return null;
        }
        try {
            JsonObject o = Wire.fromJson(e.valueAsString(), JsonObject.class);
            JsonElement signed = o == null ? null : o.get(SIGNED);
            return signed == null || !signed.isJsonPrimitive() ? null
                    : SignedValue.open(publicKey, bucket, e.key, signed.getAsString());
        } catch (JsonParseException e1) {
            return null;
        }
    }

    /** Entrées authentiques parmi {@code raw}. */
    List<KeyValueApi.Entry> verified(List<KeyValueApi.Entry> raw, String bucket) {
        List<KeyValueApi.Entry> out = new ArrayList<KeyValueApi.Entry>();
        for (KeyValueApi.Entry e : raw) {
            SignedValue v = open(e, bucket);
            if (v != null && v.payload != null) {
                out.add(new KeyValueApi.Entry(e.key, v.payload.getBytes(NatsMessaging.UTF8), e.revision));
            }
        }
        return out;
    }

    KeyValueApi bucket(KeyValueApi raw, String bucket) {
        return new SignedBucket(raw, bucket);
    }

    /**
     * Le JSON de chaque valeur garde ses champs, pour les bridges d'avant la signature, et reçoit un champ
     * {@code signed} : le seul que lisent les bridges actuels.
     */
    private final class SignedBucket implements KeyValueApi {
        private final KeyValueApi raw;
        private final String bucket;

        SignedBucket(KeyValueApi raw, String bucket) {
            this.raw = raw;
            this.bucket = bucket;
        }

        private byte[] sign(String key, Entry current, JsonObject value, String payload) {
            SignedValue v = open(current, bucket);
            value.addProperty(SIGNED, SignedValue.sign(privateKey, bucket, key, payload, issue(v == null ? 0 : v.issuedAt)));
            return Wire.toJson(value).getBytes(NatsMessaging.UTF8);
        }

        private byte[] sign(String key, byte[] value) {
            if (!canSign()) {
                return value;
            }
            written.add(key);
            String json = new String(value, NatsMessaging.UTF8);
            return sign(key, raw.get(key), Wire.fromJson(json, JsonObject.class), json);
        }

        private Entry verified(Entry e, SignedValue v) {
            return new Entry(e.key, v.payload == null ? null : v.payload.getBytes(NatsMessaging.UTF8), e.revision);
        }

        @Override
        public Entry get(String key) {
            Entry e = raw.get(key);
            SignedValue v = open(e, bucket);
            return v == null || v.payload == null ? null : verified(e, v);
        }

        @Override
        public long put(String key, byte[] value) {
            return raw.put(key, sign(key, value));
        }

        @Override
        public long update(String key, byte[] value, long expectedRevision) {
            return raw.update(key, sign(key, value), expectedRevision);
        }

        /**
         * Écrit une entrée signée vide, qui expire avec le bucket : le marqueur de suppression de NATS est falsifiable. Les
         * anciens bridges y voient un service arrêté. Sans effet si l'entrée est déjà supprimée.
         */
        @Override
        public void delete(String key) {
            if (!canSign()) {
                raw.delete(key);
                return;
            }
            Entry current = raw.get(key);
            SignedValue v = open(current, bucket);
            // même absente ou falsifiée, une entrée écrite ici est encore connue des bridges
            if (!written.remove(key) && (current == null || v != null && v.payload == null)) {
                return;
            }
            JsonObject stopped = new JsonObject();
            stopped.addProperty("name", key);
            stopped.addProperty("phase", "Stopped");
            raw.put(key, sign(key, current, stopped, null));
        }

        /** Ne transmet que les valeurs signées plus récentes que la précédente ; le reste est ignoré, sans effet. */
        private Watcher filter(final Watcher watcher) {
            final Map<String, Long> accepted = new ConcurrentHashMap<String, Long>();
            return e -> {
                SignedValue v = open(e, bucket);
                Long last = accepted.get(e.key);
                if (v != null && (last == null || v.issuedAt > last)) {
                    accepted.put(e.key, v.issuedAt);
                    watcher.changed(verified(e, v));
                }
            };
        }

        @Override
        public Subscription watch(String keyPattern, Watcher watcher) {
            return raw.watch(keyPattern, filter(watcher));
        }

        @Override
        public Subscription watchWithCurrent(String keyPattern, Watcher watcher) {
            return raw.watchWithCurrent(keyPattern, filter(watcher));
        }
    }
}
