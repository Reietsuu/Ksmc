package io.ksmc.wire.queue;

import java.util.ArrayList;
import java.util.List;

/** Joueurs en attente sur un proxy, envoyés en entier à chaque demande ; la réponse est un {@link QueueReply}. */
public class QueueRequest {
    public List<Waiting> waiting = new ArrayList<Waiting>();

    /** Joueur en attente d'une place dans une task. */
    public static class Waiting {
        public String uuid;
        public String name;
        public String task;
        /** Début de l'attente, en millisecondes. */
        public long since;
        public boolean priority;
        /** Places demandées ensemble, sur le même service : plus d'une pour le chef d'un groupe. */
        public int size = 1;
    }
}
