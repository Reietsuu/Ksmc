package io.ksmc.controller.backup;

/** Opération de sauvegarde refusée ; {@code code} et {@code status} sont repris tels quels par l'API REST. */
public final class BackupException extends Exception {
    private final int status;
    private final String code;

    BackupException(int status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public int status() {
        return status;
    }

    public String code() {
        return code;
    }
}
