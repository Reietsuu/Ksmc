package io.ksmc.wire.party;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Commande {@code /party} d'un joueur, transmise par son proxy. */
public class PartyRequest {
    public enum Action { INVITE, ACCEPT, LEAVE, KICK }

    public Action action;
    public String uuid;
    public String name;
    /** Nom du joueur visé ; ACCEPT : celui qui a invité, ou {@code null} pour la dernière invitation. */
    public String target;

    public static class Reply {
        public String error;
        /** Réponse au joueur. */
        public List<String> lines = new ArrayList<String>();
        /** Messages aux autres joueurs, par UUID. */
        public Map<String, String> notify = new LinkedHashMap<String, String>();
    }
}
