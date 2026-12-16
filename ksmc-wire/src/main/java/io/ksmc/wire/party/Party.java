package io.ksmc.wire.party;

import java.util.LinkedHashMap;
import java.util.Map;

/** Groupe d'amis : les membres suivent le chef de serveur en serveur. */
public class Party {
    public static final String BUCKET = "party";
    /** Nom du module dans les sujets de demande. */
    public static final String MODULE = "party";
    public static final String SETTINGS_KEY = "settings";
    /** Préfixe des clés des groupes : {@code party.<uuid du chef>}. */
    public static final String PARTY_KEY = "party.";

    public String leader;
    /** Nom par UUID, chef compris, dans l'ordre d'arrivée. */
    public Map<String, String> members = new LinkedHashMap<String, String>();

    /** Réglages lus par les proxies ; leur présence signale que le module est actif. */
    public static class Settings {
        /** Suivre le chef aussi quand il revient au lobby. */
        public boolean followToLobby;
    }
}
