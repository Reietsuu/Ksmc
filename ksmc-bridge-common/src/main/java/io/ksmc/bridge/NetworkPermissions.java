package io.ksmc.bridge;

import io.ksmc.wire.messaging.SignedValue;
import io.ksmc.wire.permissions.PermissionResolver;
import java.security.PublicKey;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Permissions du réseau vues par ce service : copie locale du bucket {@code permissions}, dont seules les entrées signées
 * par le controller comptent. Reste valable quand le cloud est injoignable ; sans module de permissions, ne se prononce jamais.
 */
public final class NetworkPermissions {
    private final PermissionResolver resolver;
    private final PublicKey key;
    /** Date de la dernière valeur acceptée par clé : une valeur plus ancienne, même bien signée, est un rejeu. */
    private final Map<String, Long> accepted = new ConcurrentHashMap<String, Long>();

    /** @param signingKey clé publique du controller, ou {@code null} : aucune entrée n'est acceptée */
    NetworkPermissions(String task, String signingKey, PermissionResolver.Clock clock) {
        this.resolver = new PermissionResolver(task, clock);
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

    /** Applique une valeur brute du bucket ; vrai si elle a été acceptée. */
    boolean apply(String entry, String raw) {
        SignedValue v = key == null ? null : SignedValue.open(key, PermissionResolver.BUCKET, entry, raw);
        if (v == null) {
            return false;
        }
        Long last = accepted.get(entry);
        if (last != null && v.issuedAt <= last) {
            return false;
        }
        try {
            resolver.apply(entry, v.payload);
        } catch (com.google.gson.JsonParseException unreadable) {
            return false;
        }
        accepted.put(entry, v.issuedAt);
        return true;
    }

    /** Vrai ou faux si le réseau se prononce, {@code null} sinon : la plateforme décide alors. */
    public Boolean check(String uuid, String permission) {
        PermissionResolver.Decision d = resolver.check(uuid, permission);
        return d == null ? null : d.value;
    }

    public PermissionResolver resolver() {
        return resolver;
    }
}
