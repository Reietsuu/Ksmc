package io.ksmc.wire.queue;

import java.util.HashMap;
import java.util.Map;

/** Place de chaque joueur du proxy demandeur, par UUID. */
public class QueueReply {
    public Map<String, Ticket> tickets = new HashMap<String, Ticket>();

    public static class Ticket {
        /** À partir de 1. */
        public int position;
        public int size;
        /** Service où envoyer le joueur maintenant, ou {@code null} : attendre. */
        public String service;
    }
}
