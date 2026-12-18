package io.ksmc.controller.cluster;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.ksmc.messaging.nats.NatsMessaging;
import io.ksmc.wire.messaging.Identity;
import io.nats.client.Message;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Plusieurs clusters pour un même réseau : les controllers des clusters membres utilisent le NATS du cluster principal. Un membre
 * s'annonce dans le bucket {@value #BUCKET} avec l'émetteur de ses jetons de Pods et vérifie, à la demande du principal, ceux de ses
 * services ; le principal, qui seul répond à l'auth callout NATS, lui envoie les jetons qu'il ne reconnaît pas.
 */
public final class ClusterFederation {
    private static final Logger LOG = LoggerFactory.getLogger(ClusterFederation.class);
    public static final String BUCKET = "clusters";
    static final Duration TTL = Duration.ofMinutes(2);
    static final Duration VERIFY_TIMEOUT = Duration.ofSeconds(3);
    static final Path SA_TOKEN = Path.of("/var/run/secrets/kubernetes.io/serviceaccount/token");

    private ClusterFederation() {
    }

    static String verifySubject(String namespace, String cluster) {
        return "ksmc." + namespace + ".cluster." + cluster + ".verify";
    }

    /** Émetteur ({@code iss}) d'un jeton de compte de service, sans vérifier sa signature ; {@code null} si illisible. */
    static String issuer(String token) {
        try {
            String[] parts = token.split("\\.");
            JsonObject claims = JsonParser.parseString(new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8))
                    .getAsJsonObject();
            return claims.has("iss") ? claims.get("iss").getAsString() : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    static String ownIssuer() {
        try {
            return issuer(Files.readString(SA_TOKEN).trim());
        } catch (IOException e) {
            return null;
        }
    }

    /**
     * Côté membre : annonce périodique et vérification des jetons de ses services.
     * @param local service d'un jeton de Pod de ce cluster (TokenReview local)
     */
    public static void serve(NatsMessaging m, String namespace, String cluster, Function<String, Optional<Identity>> local, Clock clock)
            throws IOException {
        serve(m, namespace, cluster, ownIssuer(), local, clock);
    }

    static void serve(NatsMessaging m, String namespace, String cluster, String issuer, Function<String, Optional<Identity>> local,
            Clock clock) throws IOException {
        m.ensureBucket(BUCKET, TTL);
        if (issuer == null) {
            LOG.warn("Émetteur des jetons du cluster inconnu : les services de {} ne pourront pas se connecter à NATS", cluster);
        }
        m.connection().createDispatcher(msg -> Thread.ofVirtual().name("ksmc-cluster-verify").start(() -> answer(m, msg, local)))
                .subscribe(verifySubject(namespace, cluster));
        Thread.ofVirtual().name("ksmc-cluster-announce").start(() -> {
            while (!Thread.currentThread().isInterrupted()) {
                try {
                    JsonObject entry = new JsonObject();
                    entry.addProperty("issuer", issuer);
                    entry.addProperty("updatedAt", clock.instant().toString());
                    m.keyValue(BUCKET).put(cluster, entry.toString().getBytes(StandardCharsets.UTF_8));
                } catch (RuntimeException e) {
                    LOG.debug("Annonce du cluster {} : {}", cluster, e.getMessage());
                }
                try {
                    Thread.sleep(TTL.toMillis() / 4);
                } catch (InterruptedException e) {
                    return;
                }
            }
        });
        LOG.info("Cluster membre {} : annoncé au cluster principal (émetteur {})", cluster, issuer);
    }

    private static void answer(NatsMessaging m, Message msg, Function<String, Optional<Identity>> local) {
        String token = new String(msg.getData(), StandardCharsets.UTF_8);
        JsonObject reply = new JsonObject();
        try {
            local.apply(token).ifPresent(id -> {
                reply.addProperty("service", id.sender.name);
                reply.addProperty("task", id.task);
                reply.addProperty("environment", id.environment);
            });
        } catch (RuntimeException e) {
            LOG.warn("Vérification d'un jeton pour le cluster principal : {}", e.toString());
        }
        m.connection().publish(msg.getReplyTo(), reply.toString().getBytes(StandardCharsets.UTF_8));
    }

    /** Côté principal : service d'un jeton émis par un cluster membre, vérifié par ce membre. */
    public static Function<String, Optional<Identity>> remote(Supplier<NatsMessaging> messaging, String namespace) {
        return token -> {
            NatsMessaging m = messaging.get();
            String issuer = issuer(token);
            if (m == null || issuer == null) {
                return Optional.empty();
            }
            try {
                for (var entry : m.entries(BUCKET)) {
                    JsonObject value = JsonParser.parseString(new String(entry.value, StandardCharsets.UTF_8)).getAsJsonObject();
                    if (value.has("issuer") && !value.get("issuer").isJsonNull() && issuer.equals(value.get("issuer").getAsString())) {
                        Message reply = m.connection().request(verifySubject(namespace, entry.key),
                                token.getBytes(StandardCharsets.UTF_8), VERIFY_TIMEOUT);
                        return reply == null ? Optional.empty() : identity(namespace, new String(reply.getData(), StandardCharsets.UTF_8));
                    }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (RuntimeException e) {
                LOG.warn("Jeton d'un cluster membre non vérifié : {}", e.toString());
            }
            return Optional.empty();
        };
    }

    static Optional<Identity> identity(String namespace, String json) {
        JsonObject o = JsonParser.parseString(json).getAsJsonObject();
        if (!o.has("service")) {
            return Optional.empty();
        }
        return Optional.of(Identity.service(namespace, o.get("service").getAsString(), text(o, "task"), text(o, "environment")));
    }

    private static String text(JsonObject o, String key) {
        return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsString() : null;
    }
}
