package io.ksmc.bridge.bukkit;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

class BukkitSidebarTest {
    private static String split(String text, int max) {
        BukkitSidebar.Line l = BukkitSidebar.split(text, max);
        assertThat(l.prefix.length()).isLessThanOrEqualTo(max);
        assertThat(l.suffix.length()).isLessThanOrEqualTo(max);
        return l.prefix + "|" + l.suffix;
    }

    @Test
    void splitsLongLinesAndKeepsTheirColor() {
        assertThat(split("§7Serveur", 16)).isEqualTo("§7Serveur|");
        assertThat(split("§7Serveur §fbedwars-1", 16)).isEqualTo("§7Serveur §fbedw|§fars-1");
        // le « § » n'est pas séparé de sa couleur
        assertThat(split("0123456789abcde§cfin", 16)).isEqualTo("0123456789abcde|§r§cfin");
        assertThat(split("0123456789abcdefghijklmnopqrstuvwxyz", 16)).isEqualTo("0123456789abcdef|§rghijklmnopqrst");
    }

    @Test
    void everyLineHasItsOwnName() {
        Set<String> names = new HashSet<>();
        for (int i = 0; i < 15; i++) {
            names.add(BukkitSidebar.entry(i));
        }
        assertThat(names).hasSize(15).allMatch(n -> n.length() == 2);
    }
}
