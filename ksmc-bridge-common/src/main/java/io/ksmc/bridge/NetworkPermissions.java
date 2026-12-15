package io.ksmc.bridge;

import io.ksmc.wire.permissions.PermissionResolver;

/**
 * Permissions du réseau vues par ce service : copie locale du bucket {@code permissions}. Reste valable quand le cloud est
 * injoignable ; sans module de permissions, ne se prononce jamais.
 */
public final class NetworkPermissions {
    private final PermissionResolver resolver;
    final SignedEntries entries;

    NetworkPermissions(String task, String signingKey, PermissionResolver.Clock clock) {
        resolver = new PermissionResolver(task, clock);
        entries = new SignedEntries(PermissionResolver.BUCKET, signingKey, new SignedEntries.Sink() {
            public void apply(String key, String json) {
                resolver.apply(key, json);
            }
        });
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
