package io.ksmc.controller.messaging;

import io.ksmc.wire.messaging.KeyValueApi;
import io.ksmc.wire.messaging.SignedValue;
import io.ksmc.wire.messaging.Subscription;
import java.nio.charset.StandardCharsets;
import java.time.Clock;

/**
 * Bucket dont les valeurs sont signées à l'écriture et vérifiées à la lecture ({@link SignedValue}). Une valeur étrangère
 * est vue comme absente. Une suppression écrit une valeur vide signée : le marqueur de NATS, lui, est falsifiable.
 */
public final class SignedKeyValue implements KeyValueApi {
    private final KeyValueApi raw;
    private final String bucket;
    private final SigningKey key;
    private final Clock clock;

    public SignedKeyValue(KeyValueApi raw, String bucket, SigningKey key, Clock clock) {
        this.raw = raw;
        this.bucket = bucket;
        this.key = key;
        this.clock = clock;
    }

    private SignedValue open(Entry e) {
        return e == null ? null : SignedValue.open(key.publicKey, bucket, e.key, e.valueAsString());
    }

    private Entry verified(Entry e) {
        SignedValue v = open(e);
        return new Entry(e.key, v == null || v.payload == null ? null : v.payload.getBytes(StandardCharsets.UTF_8), e.revision);
    }

    /** Date strictement croissante, même si l'horloge de ce controller retarde sur celle du précédent. */
    private byte[] sign(String entry, byte[] value) {
        SignedValue current = open(raw.get(entry));
        long issuedAt = Math.max(clock.millis(), current == null ? 0 : current.issuedAt + 1);
        return SignedValue.sign(key.privateKey, bucket, entry, value == null ? null
                : new String(value, StandardCharsets.UTF_8), issuedAt).getBytes(StandardCharsets.UTF_8);
    }

    @Override
    public Entry get(String entry) {
        Entry e = raw.get(entry);
        Entry v = e == null ? null : verified(e);
        return v == null || v.value == null ? null : v;
    }

    @Override
    public long put(String entry, byte[] value) {
        return raw.put(entry, sign(entry, value));
    }

    @Override
    public long update(String entry, byte[] value, long expectedRevision) {
        return raw.update(entry, sign(entry, value), expectedRevision);
    }

    @Override
    public void delete(String entry) {
        raw.put(entry, sign(entry, null));
    }

    @Override
    public Subscription watch(String keyPattern, Watcher watcher) {
        return raw.watch(keyPattern, e -> watcher.changed(verified(e)));
    }

    @Override
    public Subscription watchWithCurrent(String keyPattern, Watcher watcher) {
        return raw.watchWithCurrent(keyPattern, e -> watcher.changed(verified(e)));
    }
}
