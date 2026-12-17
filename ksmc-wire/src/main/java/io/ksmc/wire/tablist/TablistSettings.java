package io.ksmc.wire.tablist;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Réglages de la liste des joueurs (touche Tab) lus par les proxies ; leur présence signale que le module est actif. */
public class TablistSettings {
    public static final String BUCKET = "tablist";
    public static final String SETTINGS_KEY = "settings";

    /** Lignes au-dessus et en dessous de la liste ; les deux vides : celles des serveurs sont laissées. */
    public List<String> header = new ArrayList<String>(Arrays.asList("", "&b&lMon réseau", "&7{online}&8/&7{max} &7joueurs", ""));
    public List<String> footer = new ArrayList<String>(Arrays.asList("", "&7Serveur &f{server} &8| &7Ping &f{ping} ms", ""));
    /** Nom de chaque joueur dans la liste ; vide : celui donné par le serveur est laissé. */
    public String playerFormat = "{prefix}{player}{suffix}";
    /** Nom des joueurs des autres serveurs, ajoutés à la liste ; vide : la liste ne montre que le serveur du joueur. */
    public String otherServersFormat = "";
    /** Joueurs du groupe de plus haute priorité en premier (clients 1.21.2 ou plus récents). */
    public boolean sortByGroup = true;
    public int refreshSeconds = 2;
    /** Tableau des scores affiché par les serveurs Bukkit : 15 lignes au plus ; vide : aucun tableau. */
    public List<String> sidebar = new ArrayList<String>();
    public String sidebarTitle = "&b&lMon réseau";
    /** Tasks dont les serveurs affichent le tableau ; vide : toutes. */
    public List<String> sidebarTasks = new ArrayList<String>();
}
