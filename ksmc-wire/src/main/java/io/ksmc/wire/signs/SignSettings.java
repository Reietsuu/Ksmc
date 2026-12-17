package io.ksmc.wire.signs;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Réglages des panneaux (bucket KV {@code signs}, clé {@code settings}). */
public class SignSettings {
    public static final String ONLINE = "online";
    public static final String FULL = "full";
    public static final String STARTING = "starting";
    public static final String MAINTENANCE = "maintenance";
    public static final String SEARCHING = "searching";

    /** Situation → quatre lignes ; codes {@code &} et {@code {name} {task} {online} {max} {state} {motd}}. */
    public Map<String, List<String>> layouts = new LinkedHashMap<String, List<String>>();
    /** Couleurs de Minecraft, dans l'ordre de leurs numéros d'avant la version 1.13. */
    public static final List<String> COLORS = java.util.Collections.unmodifiableList(Arrays.asList("white", "orange", "magenta",
            "light_blue", "yellow", "lime", "pink", "gray", "light_gray", "cyan", "purple", "blue", "brown", "green", "red", "black"));
    /** Situation → couleur du bloc qui porte le panneau, s'il est déjà teint ; absente : bloc inchangé. */
    public Map<String, String> blocks = new LinkedHashMap<String, String>();
    /** Nom affiché au-dessus des PNJ : {@code {task} {online} {services}}, somme des services proposés. */
    public String npcText = "&a&l{task} &7({online} joueurs)";
    /** États de service jamais proposés. */
    public List<String> hiddenStates = new ArrayList<String>(Arrays.asList("INGAME"));

    private static final Map<String, List<String>> DEFAULTS = new LinkedHashMap<String, List<String>>();

    static {
        DEFAULTS.put(ONLINE, Arrays.asList("&1{name}", "&2&lOuvert", "&0{online}/{max}", "&8{state}"));
        DEFAULTS.put(FULL, Arrays.asList("&1{name}", "&6&lComplet", "&0{online}/{max}", "&8{state}"));
        DEFAULTS.put(STARTING, Arrays.asList("&1{name}", "&7Démarrage...", "", ""));
        DEFAULTS.put(MAINTENANCE, Arrays.asList("&1{name}", "&cMaintenance", "", ""));
        DEFAULTS.put(SEARCHING, Arrays.asList("&1{task}", "&7Recherche d'un", "&7serveur...", ""));
    }

    /** Situations reconnues. */
    public static java.util.Set<String> situations() {
        return DEFAULTS.keySet();
    }

    /** Ligne {@code i} (0 à 3) d'une situation ; texte par défaut si la situation n'est pas configurée. */
    String line(String situation, int i) {
        List<String> lines = layouts == null ? null : layouts.get(situation);
        if (lines == null) {
            lines = DEFAULTS.get(situation);
        }
        String line = i < lines.size() ? lines.get(i) : null;
        return line == null ? "" : line;
    }
}
