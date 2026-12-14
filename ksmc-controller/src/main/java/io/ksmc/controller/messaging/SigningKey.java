package io.ksmc.controller.messaging;

import io.fabric8.kubernetes.api.model.Secret;
import io.fabric8.kubernetes.api.model.SecretBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientException;
import io.ksmc.api.model.Ksmc;
import io.ksmc.wire.messaging.SignedValue;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Base64;

/** Clé (ECDSA P-256, vérifiable dès Java 8) signant les valeurs sensibles ; les Pods reçoivent la clé publique. */
public final class SigningKey {
    public static final String SECRET = "ksmc-signing-key";

    final PrivateKey privateKey;
    final PublicKey publicKey;
    /** Clé publique X.509 en base64, donnée aux services ({@code KSMC_SIGNING_KEY}). */
    public final String encodedPublicKey;

    private SigningKey(String privateKey, String publicKey) {
        try {
            this.privateKey = KeyFactory.getInstance("EC")
                    .generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(privateKey)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("invalid signing key in Secret " + SECRET, e);
        }
        this.publicKey = SignedValue.publicKey(publicKey);
        this.encodedPublicKey = publicKey;
    }

    static SigningKey generate() {
        KeyPair pair = newPair();
        return new SigningKey(base64(pair.getPrivate().getEncoded()), base64(pair.getPublic().getEncoded()));
    }

    private static KeyPair newPair() {
        try {
            KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
            g.initialize(new ECGenParameterSpec("secp256r1"));
            return g.generateKeyPair();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Clé du Secret {@value #SECRET}, créée au premier démarrage. */
    public static SigningKey load(KubernetesClient client, String namespace) {
        var secrets = client.secrets().inNamespace(namespace);
        Secret secret = secrets.withName(SECRET).get();
        if (secret == null) {
            KeyPair pair = newPair();
            try {
                secret = secrets.resource(new SecretBuilder().withNewMetadata().withName(SECRET)
                        .addToLabels(Ksmc.LABEL_MANAGED_BY, Ksmc.MANAGED_BY).endMetadata()
                        .addToData("key", base64(base64(pair.getPrivate().getEncoded()).getBytes(StandardCharsets.UTF_8)))
                        .addToData("public", base64(base64(pair.getPublic().getEncoded()).getBytes(StandardCharsets.UTF_8)))
                        .build()).create();
            } catch (KubernetesClientException e) {
                if (e.getCode() != 409) {
                    throw e;
                }
                secret = secrets.withName(SECRET).require();
            }
        }
        return new SigningKey(decode(secret.getData().get("key")), decode(secret.getData().get("public")));
    }

    private static String base64(byte[] data) {
        return Base64.getEncoder().encodeToString(data);
    }

    private static String decode(String data) {
        return new String(Base64.getDecoder().decode(data), StandardCharsets.UTF_8);
    }
}
