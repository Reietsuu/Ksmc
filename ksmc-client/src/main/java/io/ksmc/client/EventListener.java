package io.ksmc.client;

import com.google.gson.JsonObject;

/** Réception des événements du cloud ({@code service.started}, {@code player.joined}...). */
public interface EventListener {

    /** Un événement : {@code type}, {@code sequence}, {@code data}... */
    void onEvent(JsonObject event);

    /** Connexion (ou reconnexion) établie. */
    default void onConnected() {
    }

    /**
     * Coupure ou erreur. Le flux SSE se reconnecte seul, sauf après une erreur de l'API (permission manquante...) : il est
     * alors fermé.
     */
    default void onError(Throwable error) {
    }
}
