package io.ksmc.wire.sanctions;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Réglages du module lus par les bridges ; leur présence signale que le module est actif. */
public class SanctionSettings {
    public String banMessage = "&cTu es banni du réseau.\n&7Motif : &f{reason}\n&7Fin : &f{end}\n&8Réf. {id}";
    public String muteMessage = "&cTu ne peux pas écrire. &7Motif : &f{reason} &7- fin : &f{end}";
    public String warnMessage = "&e&lAvertissement &7- &f{reason}";
    /** Pour l'équipe, à chaque signalement. */
    public String reportMessage = "&c[Signalement] &f{player} &7sur &f{server}&7 : &f{reason} &8(/reports)";
    /** Commandes refusées à un joueur mute, sans barre oblique. */
    public List<String> mutedCommands = new ArrayList<String>(Arrays.asList("msg", "tell", "w", "whisper", "m", "r", "reply",
            "me", "say", "teammsg", "tm"));
    /** Commandes de sanction sur les proxies. */
    public boolean commands = true;
}
