package io.ksmc.client;

import com.google.gson.JsonObject;

/** Réception de la console d'un service. */
public interface ConsoleListener {

    /** Une ligne de log. */
    void onLine(String line);

    /** Autre message : résultat d'une commande ({@code command}), erreur ({@code error}), fin des logs ({@code end}). */
    default void onMessage(JsonObject message) {
    }

    /** Console fermée (service arrêté, permission retirée, {@link Console#close}). */
    default void onClose(int code, String reason) {
    }

    default void onError(Throwable error) {
    }
}
