package io.ksmc.client;

/** Échec d'un appel au controller : réseau, réponse illisible, ou erreur de l'API ({@link KsmcApiException}). */
public class KsmcException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public KsmcException(String message) {
        super(message);
    }

    public KsmcException(String message, Throwable cause) {
        super(message, cause);
    }
}
