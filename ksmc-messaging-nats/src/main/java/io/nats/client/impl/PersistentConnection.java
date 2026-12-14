package io.nats.client.impl;

import io.nats.client.Connection;
import io.nats.client.Options;
import java.io.IOException;

/**
 * Connexion jnats qui ne renonce jamais : jnats ferme définitivement une connexion refusée deux fois de suite, or
 * NATS refuse les services tant que le controller, qui les authentifie (Auth Callout), est absent. Dans le paquet de
 * jnats car {@link NatsConnection} n'est pas publique.
 */
public final class PersistentConnection extends NatsConnection {

    private PersistentConnection(Options options) {
        super(options);
    }

    /** Bloquant jusqu'à la première connexion réussie. */
    public static Connection open(Options options) throws IOException, InterruptedException {
        PersistentConnection c = new PersistentConnection(options);
        c.connect(true);
        return c;
    }

    @Override
    protected boolean isAuthenticationError(String err) {
        return false;
    }
}
