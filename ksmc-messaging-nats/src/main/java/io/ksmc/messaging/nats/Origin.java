package io.ksmc.messaging.nats;

import io.nats.client.Message;
import io.nats.client.impl.Headers;
import io.nats.client.impl.NatsMessage;
import java.nio.charset.Charset;

/**
 * Origine d'un message. Les droits NATS portent sur celui qui publie ; or un service peut faire publier un autre à sa
 * place : le serveur (livraison d'un consommateur JetStream ou lecture directe d'un stream sur le sujet de son choix)
 * ou un composant qui répond à une requête. Les sujets sensibles écartent donc ces messages.
 */
public final class Origin {
    /** En-tête posé par le controller sur ses commandes ; une réponse à une requête ne le porte jamais. */
    private static final String COMMAND_HEADER = "Ksmc-Command";

    /** En-tête d'une demande à un module : absent d'une réponse qu'un service aurait détournée vers ce sujet. */
    private static final String REQUEST_HEADER = "Ksmc-Request";

    private Origin() {
    }

    /** Vrai si le message a été publié directement, et non relayé par JetStream. */
    public static boolean isDirect(Message msg) {
        String reply = msg.getReplyTo();
        return !msg.isJetStream() && (reply == null || !reply.startsWith("$JS."))
                && (msg.getHeaders() == null || msg.getHeaders().getLast("Nats-Stream") == null);
    }

    /** Commande console envoyée par le controller. */
    public static Message command(String subject, String command) {
        return NatsMessage.builder().subject(subject).headers(new Headers().add(COMMAND_HEADER, "1"))
                .data(command.getBytes(Charset.forName("UTF-8"))).build();
    }

    /** Demande d'un service à un module. */
    public static Message request(String subject, String body) {
        return NatsMessage.builder().subject(subject).headers(new Headers().add(REQUEST_HEADER, "1"))
                .data(body.getBytes(Charset.forName("UTF-8"))).build();
    }

    public static boolean isRequest(Message msg) {
        return isDirect(msg) && msg.getHeaders() != null && msg.getHeaders().getLast(REQUEST_HEADER) != null;
    }

    public static boolean isCommand(Message msg) {
        return isDirect(msg) && msg.getHeaders() != null && msg.getHeaders().getLast(COMMAND_HEADER) != null;
    }
}
