package io.ksmc.controller.messaging;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.fabric8.kubernetes.api.model.Secret;
import io.fabric8.kubernetes.api.model.SecretBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientException;
import io.ksmc.api.model.Ksmc;
import io.ksmc.controller.internal.InternalApi;
import io.ksmc.controller.internal.PodAuthenticator;
import io.ksmc.messaging.nats.ServicePermissions;
import io.ksmc.wire.messaging.Identity;
import io.nats.client.Connection;
import io.nats.client.Message;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Auth Callout NATS : le serveur demande au controller d'authentifier chaque connexion qui n'utilise pas un compte
 * statique. Le controller reconnaît le Pod à son jeton et répond par un utilisateur limité aux sujets du service
 * ({@link ServicePermissions}).
 */
public final class NatsAuthCallout {
    /** Clé de signature ({@code key}) et sa clé publique ({@code issuer}), lue par la configuration du serveur NATS. */
    public static final String SECRET = "ksmc-nats-callout";
    static final String SUBJECT = "$SYS.REQ.USER.AUTH";
    /** Une seule réponse par requête reçue, dans ce délai (une requête de channel peut demander un délai long). */
    private static final Duration REPLY_TTL = Duration.ofMinutes(2);
    private static final Logger LOG = LoggerFactory.getLogger(NatsAuthCallout.class);

    private final NKey key;
    private final Function<String, Optional<Identity>> services;
    private final Clock clock;

    /** @param services service auquel appartient un jeton de Pod */
    NatsAuthCallout(NKey key, Function<String, Optional<Identity>> services, Clock clock) {
        this.key = key;
        this.services = services;
        this.clock = clock;
    }

    /** Avec la clé du Secret {@value #SECRET}, créée au premier démarrage : le Pod NATS attend ce Secret pour démarrer. */
    public static NatsAuthCallout create(KubernetesClient client, String namespace, PodAuthenticator pods, Clock clock) {
        return create(client, namespace, pods, clock, token -> Optional.empty());
    }

    /** @param others jetons des Pods d'autres clusters du réseau (multi-cluster), essayés après ceux de ce cluster */
    public static NatsAuthCallout create(KubernetesClient client, String namespace, PodAuthenticator pods, Clock clock,
            Function<String, Optional<Identity>> others) {
        Function<String, Optional<Identity>> local = localServices(client, namespace, pods);
        return new NatsAuthCallout(signingKey(client, namespace), token -> local.apply(token).or(() -> others.apply(token)), clock);
    }

    /** Service auquel appartient un jeton de Pod de ce cluster. */
    public static Function<String, Optional<Identity>> localServices(KubernetesClient client, String namespace, PodAuthenticator pods) {
        return token -> pods.authenticate(token).flatMap(id -> InternalApi.servicePod(client, id, namespace)).map(pod -> {
            Map<String, String> labels = pod.getMetadata().getLabels();
            return Identity.service(namespace, labels.get(Ksmc.LABEL_SERVICE), labels.get(Ksmc.LABEL_TASK),
                    labels.get(Ksmc.LABEL_ENVIRONMENT));
        });
    }

    static NKey signingKey(KubernetesClient client, String namespace) {
        var secrets = client.secrets().inNamespace(namespace);
        Secret secret = secrets.withName(SECRET).get();
        if (secret == null) {
            NKey.Generated pair = NKey.generate();
            try {
                secret = secrets.resource(new SecretBuilder().withNewMetadata().withName(SECRET)
                        .addToLabels(Ksmc.LABEL_MANAGED_BY, Ksmc.MANAGED_BY).endMetadata()
                        .addToData("issuer", encode(pair.publicKey())).addToData("key", encode(pair.privateKey()))
                        .build()).create();
            } catch (KubernetesClientException e) {
                if (e.getCode() != 409) {
                    throw e;
                }
                secret = secrets.withName(SECRET).require();
            }
        }
        return NKey.of(decode(secret.getData().get("key")), decode(secret.getData().get("issuer")));
    }

    private static String encode(String value) {
        return Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    private static String decode(String value) {
        return new String(Base64.getDecoder().decode(value), StandardCharsets.UTF_8);
    }

    void attach(Connection connection) {
        connection.createDispatcher(msg -> Thread.ofVirtual().name("nats-auth").start(() -> answer(connection, msg)))
                .subscribe(SUBJECT);
    }

    private void answer(Connection connection, Message msg) {
        try {
            connection.publish(msg.getReplyTo(), respond(new String(msg.getData(), StandardCharsets.UTF_8))
                    .getBytes(StandardCharsets.UTF_8));
        } catch (RuntimeException e) {
            // sans réponse, le serveur refuse la connexion et le service réessaie
            LOG.warn("Authentification NATS en échec : {}", e.toString());
        }
    }

    String respond(String request) {
        String payload = request.split("\\.")[1];
        JsonObject nats = JsonParser.parseString(new String(Base64.getUrlDecoder().decode(payload), StandardCharsets.UTF_8))
                .getAsJsonObject().getAsJsonObject("nats");
        String userKey = nats.get("user_nkey").getAsString();
        JsonObject options = nats.getAsJsonObject("connect_opts");
        String token = options.has("auth_token") ? options.get("auth_token").getAsString() : null;

        Map<String, Object> answer = new java.util.LinkedHashMap<>();
        Optional<Identity> id = token == null ? Optional.empty() : services.apply(token);
        if (id.isPresent()) {
            answer.put("jwt", user(userKey, id.get()));
        } else {
            String client = options.has("name") ? options.get("name").getAsString() : "?";
            LOG.warn("Connexion NATS refusée : jeton de service absent ou invalide (client annoncé : {})", client);
            answer.put("error", "invalid service token");
        }
        answer.put("type", "authorization_response");
        answer.put("version", 2);
        return key.jwt(Map.of("sub", userKey, "aud", nats.getAsJsonObject("server_id").get("id").getAsString(),
                "nats", answer), clock.instant());
    }

    private String user(String userKey, Identity id) {
        ServicePermissions p = ServicePermissions.of(id);
        return key.jwt(Map.of("sub", userKey, "aud", "$G", "name", id.sender.toString(), "nats", Map.of(
                "type", "user", "version", 2,
                "pub", Map.of("allow", p.publish),
                "sub", Map.of("allow", p.subscribe),
                "resp", Map.of("max", 1, "ttl", REPLY_TTL.toNanos()),
                "subs", -1, "data", -1, "payload", -1, "allowed_connection_types", List.of("STANDARD"))),
                clock.instant());
    }
}
