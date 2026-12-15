package io.ksmc.bridge;

import io.ksmc.wire.messaging.SignedValue;
import java.security.PublicKey;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Filtre d'un bucket signé : seules passent les valeurs signées par le controller et plus récentes que la précédente. */
final class SignedEntries {

    interface Sink {
        /** {@code json == null} : entrée supprimée. */
        void apply(String key, String json);
    }

    private final String bucket;
    private final PublicKey key;
    private final Sink sink;
    /** Date de la dernière valeur acceptée par clé : une valeur plus ancienne, même bien signée, est un rejeu. */
    private final Map<String, Long> accepted = new ConcurrentHashMap<String, Long>();

    /** @param signingKey clé publique du controller, ou {@code null} : aucune entrée n'est acceptée */
    SignedEntries(String bucket, String signingKey, Sink sink) {
        this.bucket = bucket;
        this.sink = sink;
        PublicKey k = null;
        if (signingKey != null) {
            try {
                k = SignedValue.publicKey(signingKey);
            } catch (IllegalArgumentException invalid) {
                k = null;
            }
        }
        this.key = k;
    }

    String bucket() {
        return bucket;
    }

    /** Applique une valeur brute du bucket ; vrai si elle a été acceptée. */
    boolean apply(String entry, String raw) {
        SignedValue v = key == null ? null : SignedValue.open(key, bucket, entry, raw);
        if (v == null) {
            return false;
        }
        Long last = accepted.get(entry);
        if (last != null && v.issuedAt <= last) {
            return false;
        }
        try {
            sink.apply(entry, v.payload);
        } catch (com.google.gson.JsonParseException unreadable) {
            return false;
        }
        accepted.put(entry, v.issuedAt);
        return true;
    }
}
