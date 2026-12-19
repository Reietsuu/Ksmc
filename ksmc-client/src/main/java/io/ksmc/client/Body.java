package io.ksmc.client;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Contenu brut envoyé au controller : fichier de template, archive, JAR, sauvegarde. */
public final class Body {
    /** Fournit le flux à envoyer ; appelé une fois par tentative. */
    interface Source {
        InputStream open() throws IOException;
    }

    private final Source source;
    private final long length;
    private final String contentType;

    private Body(Source source, long length, String contentType) {
        this.source = source;
        this.length = length;
        this.contentType = contentType;
    }

    public static Body of(byte[] bytes) {
        final byte[] copy = bytes.clone();
        return new Body(() -> new ByteArrayInputStream(copy), copy.length, "application/octet-stream");
    }

    public static Body of(String text) {
        return of(text.getBytes(StandardCharsets.UTF_8)).withContentType("text/plain; charset=utf-8");
    }

    public static Body of(Path file) throws IOException {
        final Path f = file;
        return new Body(() -> Files.newInputStream(f), Files.size(f), "application/octet-stream");
    }

    /**
     * Flux lu une seule fois : l'appel ne peut pas être rejoué après un renouvellement de session (préférer un jeton d'API
     * ou {@link #of(Path)} pour les gros envois).
     */
    public static Body of(InputStream in, long length) {
        final boolean[] used = {false};
        final InputStream stream = in;
        return new Body(() -> {
            synchronized (used) {
                if (used[0]) {
                    throw new IOException("flux déjà envoyé : impossible de rejouer la requête");
                }
                used[0] = true;
            }
            return stream;
        }, length, "application/octet-stream");
    }

    /** Même contenu, autre type MIME. */
    public Body withContentType(String type) {
        return new Body(source, length, type);
    }

    InputStream open() throws IOException {
        return source.open();
    }

    /** Taille en octets, ou -1 si inconnue (envoi par morceaux). */
    long length() {
        return length;
    }

    String contentType() {
        return contentType;
    }
}
