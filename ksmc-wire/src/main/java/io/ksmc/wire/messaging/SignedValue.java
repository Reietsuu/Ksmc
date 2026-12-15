package io.ksmc.wire.messaging;

import java.nio.charset.Charset;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;

/**
 * Valeur de bucket signée par le controller : {@code <signature>.<date>.<contenu>}. Les droits NATS ne suffisent pas pour
 * un bucket sensible, un service pouvant y faire écrire le serveur NATS à sa place (relais JetStream). La signature
 * couvre le bucket, la clé et la date : une valeur ne peut être ni forgée, ni recopiée sous une autre clé.
 */
public final class SignedValue {
    private static final Charset UTF8 = Charset.forName("UTF-8");

    /** Contenu, ou {@code null} : clé supprimée. */
    public final String payload;
    /** Date de signature (epoch ms), croissante pour une même clé : une valeur plus ancienne est un rejeu. */
    public final long issuedAt;

    private SignedValue(String payload, long issuedAt) {
        this.payload = payload;
        this.issuedAt = issuedAt;
    }

    /** @param payload contenu, ou {@code null} pour une suppression */
    public static String sign(PrivateKey key, String bucket, String entry, String payload, long issuedAt) {
        String body = payload == null ? "" : payload;
        try {
            Signature s = Signature.getInstance("SHA256withECDSA");
            s.initSign(key);
            s.update(signed(bucket, entry, issuedAt, body));
            return java.util.Base64.getEncoder().encodeToString(s.sign()) + "." + issuedAt + "." + body;
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Valeur vérifiée, ou {@code null} si elle n'a pas été signée avec cette clé pour cette entrée. */
    public static SignedValue open(PublicKey key, String bucket, String entry, String raw) {
        if (raw == null) {
            return null;
        }
        int first = raw.indexOf('.');
        int second = raw.indexOf('.', first + 1);
        if (first <= 0 || second < 0) {
            return null;
        }
        try {
            long issuedAt = Long.parseLong(raw.substring(first + 1, second));
            String body = raw.substring(second + 1);
            Signature s = Signature.getInstance("SHA256withECDSA");
            s.initVerify(key);
            s.update(signed(bucket, entry, issuedAt, body));
            return s.verify(java.util.Base64.getDecoder().decode(raw.substring(0, first)))
                    ? new SignedValue(body.isEmpty() ? null : body, issuedAt) : null;
        } catch (GeneralSecurityException e) {
            return null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** @param encoded clé publique X.509 en base64 */
    public static PublicKey publicKey(String encoded) {
        try {
            return KeyFactory.getInstance("EC")
                    .generatePublic(new X509EncodedKeySpec(java.util.Base64.getDecoder().decode(encoded)));
        } catch (GeneralSecurityException e) {
            throw new IllegalArgumentException("invalid signing key", e);
        }
    }

    private static byte[] signed(String bucket, String entry, long issuedAt, String body) {
        return (bucket + "\n" + entry + "\n" + issuedAt + "\n" + body).getBytes(UTF8);
    }
}
