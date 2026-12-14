package io.ksmc.controller.messaging;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.interfaces.EdECPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Base64;
import java.util.Map;

/**
 * Clé de compte NATS (Ed25519) et JWT signés avec elle. Écrit avec le JDK : la classe NKey de jnats exige
 * bcprov-lts8on, incompatible avec celui de fabric8.
 */
final class NKey {
    private static final int ACCOUNT_PREFIX = 0;
    private static final String BASE32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";

    private final PrivateKey privateKey;
    /** Clé publique au format NATS ({@code A...}). */
    final String publicKey;

    private NKey(PrivateKey privateKey, String publicKey) {
        this.privateKey = privateKey;
        this.publicKey = publicKey;
    }

    record Generated(String privateKey, String publicKey) {
    }

    static Generated generate() {
        try {
            var pair = java.security.KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
            return new Generated(Base64.getEncoder().encodeToString(pair.getPrivate().getEncoded()),
                    encodeAccount((EdECPublicKey) pair.getPublic()));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** @param pkcs8 clé privée PKCS#8 en base64 */
    static NKey of(String pkcs8, String publicKey) {
        try {
            return new NKey(KeyFactory.getInstance("Ed25519")
                    .generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(pkcs8))), publicKey);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new IllegalStateException("invalid NATS signing key", e);
        }
    }

    /** JWT au format NATS : {@code iss}, {@code iat} et {@code jti} sont ajoutés à {@code claims}. */
    String jwt(Map<String, Object> claims, java.time.Instant now) {
        Map<String, Object> all = new java.util.LinkedHashMap<>(claims);
        all.put("iss", publicKey);
        all.put("iat", now.getEpochSecond());
        all.put("jti", java.util.UUID.randomUUID().toString());
        String body = base64Url("{\"typ\":\"JWT\",\"alg\":\"ed25519-nkey\"}".getBytes(StandardCharsets.UTF_8)) + "."
                + base64Url(io.ksmc.wire.Wire.toJson(all).getBytes(StandardCharsets.UTF_8));
        try {
            Signature s = Signature.getInstance("Ed25519");
            s.initSign(privateKey);
            s.update(body.getBytes(StandardCharsets.UTF_8));
            return body + "." + base64Url(s.sign());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String base64Url(byte[] data) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(data);
    }

    /** Préfixe, clé brute (32 octets, petit-boutiste, bit de poids fort = parité de x) et CRC-16, en base32. */
    private static String encodeAccount(EdECPublicKey key) {
        byte[] y = key.getPoint().getY().toByteArray();
        byte[] raw = new byte[32];
        for (int i = 0; i < y.length && i < 32; i++) {
            raw[i] = y[y.length - 1 - i];
        }
        if (key.getPoint().isXOdd()) {
            raw[31] |= (byte) 0x80;
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(ACCOUNT_PREFIX);
        out.writeBytes(raw);
        int crc = crc16(out.toByteArray());
        out.write(crc & 0xff);
        out.write(crc >> 8);
        return base32(out.toByteArray());
    }

    static int crc16(byte[] data) {
        int crc = 0;
        for (byte b : data) {
            crc ^= (b & 0xff) << 8;
            for (int i = 0; i < 8; i++) {
                crc = (crc & 0x8000) != 0 ? (crc << 1) ^ 0x1021 : crc << 1;
            }
            crc &= 0xffff;
        }
        return crc;
    }

    private static String base32(byte[] data) {
        StringBuilder out = new StringBuilder();
        int buffer = 0;
        int bits = 0;
        for (byte b : data) {
            buffer = (buffer << 8) | (b & 0xff);
            bits += 8;
            while (bits >= 5) {
                out.append(BASE32.charAt((buffer >> (bits - 5)) & 31));
                bits -= 5;
            }
            buffer &= (1 << bits) - 1;
        }
        if (bits > 0) {
            out.append(BASE32.charAt((buffer << (5 - bits)) & 31));
        }
        return out.toString();
    }
}
