package io.ksmc.bridge.bukkit;

import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;

/**
 * Tableau des scores à droite de l'écran. Chaque ligne est une équipe dont le seul membre est un code couleur invisible : changer son préfixe
 * change le texte sans clignotement. S'efface devant les autres plugins : un joueur qui a déjà un tableau garde le sien. Thread principal.
 */
final class BukkitSidebar implements Listener {
    private static final String OBJECTIVE = "ksmc";

    /** Texte d'une ligne, coupé en deux pour les limites de Minecraft. */
    static final class Line {
        final String prefix;
        final String suffix;

        Line(String prefix, String suffix) {
            this.prefix = prefix;
            this.suffix = suffix;
        }
    }

    private final Map<UUID, Scoreboard> shown = new HashMap<UUID, Scoreboard>();
    /** Avant Minecraft 1.13 : 16 caractères par moitié de ligne et 32 pour le titre. */
    private final boolean legacy = !hasMaterial("KELP");

    private static boolean hasMaterial(String name) {
        return org.bukkit.Material.getMaterial(name) != null;
    }

    /** @param title {@code null} : retire le tableau */
    void show(Player p, String title, List<String> lines) {
        Scoreboard board = shown.get(p.getUniqueId());
        Scoreboard current = p.getScoreboard();
        if (title == null) {
            if (board != null && current.equals(board)) {
                p.setScoreboard(Bukkit.getScoreboardManager().getMainScoreboard());
            }
            shown.remove(p.getUniqueId());
            return;
        }
        if (board == null || !current.equals(board)) {
            if (!free(current)) {
                shown.remove(p.getUniqueId());
                return;
            }
            board = Bukkit.getScoreboardManager().getNewScoreboard();
            shown.put(p.getUniqueId(), board);
            draw(board, title, lines);
            p.setScoreboard(board);
        } else if (used(Bukkit.getScoreboardManager().getMainScoreboard())) {
            // des équipes sont apparues sur le tableau commun : le joueur doit les voir
            show(p, null, null);
        } else {
            draw(board, title, lines);
        }
    }

    /** Le joueur voit le tableau commun, et rien ne s'en sert : le remplacer ne lui fait rien perdre. */
    private static boolean free(Scoreboard current) {
        Scoreboard main = Bukkit.getScoreboardManager().getMainScoreboard();
        return current.equals(main) && !used(main);
    }

    private static boolean used(Scoreboard main) {
        if (!main.getTeams().isEmpty()) {
            return true;
        }
        for (DisplaySlot slot : DisplaySlot.values()) {
            if (main.getObjective(slot) != null) {
                return true;
            }
        }
        return false;
    }

    @SuppressWarnings("deprecation")
    private void draw(Scoreboard board, String title, List<String> lines) {
        Objective o = board.getObjective(OBJECTIVE);
        if (o == null) {
            o = board.registerNewObjective(OBJECTIVE, "dummy");
            hideNumbers(o);
            o.setDisplaySlot(DisplaySlot.SIDEBAR);
        }
        String name = cut(title, legacy ? 32 : 128);
        if (!name.equals(o.getDisplayName())) {
            o.setDisplayName(name);
        }
        for (int i = 0; i < 15; i++) {
            String entry = entry(i);
            Team t = board.getTeam("ksmc" + i);
            if (i >= lines.size()) {
                if (t != null) {
                    t.unregister();
                    board.resetScores(entry);
                }
                continue;
            }
            if (t == null) {
                t = board.registerNewTeam("ksmc" + i);
                t.addEntry(entry);
            }
            Line line = split(lines.get(i), legacy ? 16 : 64);
            if (!line.prefix.equals(t.getPrefix())) {
                t.setPrefix(line.prefix);
            }
            if (!line.suffix.equals(t.getSuffix())) {
                t.setSuffix(line.suffix);
            }
            int score = lines.size() - i;
            if (o.getScore(entry).getScore() != score) {
                o.getScore(entry).setScore(score);
            }
        }
    }

    /** Nom invisible et unique de la ligne {@code i}. */
    static String entry(int i) {
        return ChatColor.values()[i].toString();
    }

    /** La seconde moitié reprend la couleur de la première, que le nom invisible de la ligne a changée. */
    static Line split(String text, int max) {
        if (text.length() <= max) {
            return new Line(text, "");
        }
        String prefix = cut(text, max);
        String colors = ChatColor.getLastColors(prefix);
        return new Line(prefix, cut((colors.isEmpty() ? ChatColor.RESET.toString() : colors) + text.substring(prefix.length()), max));
    }

    /** Coupe sans séparer un « § » de sa couleur. */
    static String cut(String text, int max) {
        if (text.length() <= max) {
            return text;
        }
        return text.substring(0, text.charAt(max - 1) == ChatColor.COLOR_CHAR ? max - 1 : max);
    }

    /** Paper 1.20.4 et plus récent ; ailleurs les numéros restent à droite des lignes. */
    private static void hideNumbers(Objective o) {
        try {
            Class<?> format = Class.forName("io.papermc.paper.scoreboard.numbers.NumberFormat");
            Method set = Objective.class.getMethod("numberFormat", format);
            set.invoke(o, format.getMethod("blank").invoke(null));
        } catch (ReflectiveOperationException | LinkageError unsupported) {
            // numéros visibles
        }
    }

    /** Arrêt ou {@code /reload} : rend le tableau commun, sinon la nouvelle instance prendrait le nôtre pour celui d'un autre plugin. */
    void clear() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            show(p, null, null);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        shown.remove(e.getPlayer().getUniqueId());
    }
}
