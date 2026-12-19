package io.ksmc.client;

import com.google.gson.JsonObject;

/**
 * Erreur renvoyée par l'API : statut HTTP et corps uniforme {@code {"code", "message", "details"}}
 * ({@code Unauthorized}, {@code Forbidden}, {@code NotFound}, {@code Conflict}, {@code InvalidRequest},
 * {@code PasswordChangeRequired}...).
 */
public class KsmcApiException extends KsmcException {
    private static final long serialVersionUID = 1L;

    private final int status;
    private final String code;
    private final transient JsonObject details;

    public KsmcApiException(int status, String code, String message, JsonObject details) {
        super(status + " " + code + " : " + message);
        this.status = status;
        this.code = code;
        this.details = details == null ? new JsonObject() : details;
    }

    /** Statut HTTP (403, 404, 409...). */
    public int status() {
        return status;
    }

    /** Code d'erreur de l'API, par exemple {@code NotFound}. */
    public String code() {
        return code;
    }

    /** Message lisible, sans le statut ni le code. */
    public String apiMessage() {
        String m = getMessage();
        int i = m.indexOf(" : ");
        return i < 0 ? m : m.substring(i + 3);
    }

    /** Détails éventuels (jamais {@code null}). */
    public JsonObject details() {
        return details;
    }
}
