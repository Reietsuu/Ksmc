package io.ksmc.client;

/** Flux ouvert (événements) : à fermer quand il ne sert plus. */
public interface Subscription extends AutoCloseable {

    boolean isOpen();

    @Override
    void close();
}
