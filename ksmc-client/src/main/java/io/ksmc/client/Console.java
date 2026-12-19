package io.ksmc.client;

import java.io.IOException;

/** Console ouverte par {@link Services#console}. */
public final class Console implements AutoCloseable {
    private final KsmcClient client;
    private final Transport.Socket socket;

    Console(KsmcClient client, Transport.Socket socket) {
        this.client = client;
        this.socket = socket;
    }

    /** Envoie une commande (permission {@code ksmc.service.command}) ; le résultat arrive en message {@code command}. */
    public void send(String command) {
        try {
            socket.send(command);
        } catch (IOException e) {
            throw new KsmcException("console : " + e.getMessage(), e);
        }
    }

    @Override
    public void close() {
        client.untrack(this);
        socket.close();
    }
}
