package io.ksmc.cli;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import picocli.CommandLine;

class LangTest extends CliTestSupport {
    private static final Pattern FRENCH = Pattern.compile("[éèêàùçôîÉÂ«»]| : |\\bNOM\\b|\\b(ou|défaut|un|une|les|du|des)\\b");

    /** Aide complète de toutes les commandes. */
    private static void help(CommandLine cl, Set<String> lines) {
        cl.getUsageMessage().lines().forEach(lines::add);
        cl.getSubcommands().values().forEach(s -> help(s, lines));
    }

    @Test
    void allHelpTextsAreTranslated() {
        System.setProperty("ksmc.lang", "en");
        Set<String> lines = new TreeSet<>();
        help(Main.commandLine(new Main(), new String[0]), lines);
        assertThat(lines).anyMatch(l -> l.contains("Context to use (default: current)")).anyMatch(l -> l.contains("NAME"))
                .anyMatch(l -> l.startsWith("Sign in to a controller")).noneMatch(l -> l.contains("null") || l.contains("${"));
        assertThat(lines.stream().filter(l -> FRENCH.matcher(l).find())).isEmpty();

        System.setProperty("ksmc.lang", "fr");
        lines.clear();
        help(Main.commandLine(new Main(), new String[0]), lines);
        assertThat(lines).anyMatch(l -> l.contains("Contexte à utiliser (défaut : courant)")).anyMatch(l -> l.contains("NOM"));
    }

    @Test
    void allTableHeadersAreTranslated() throws IOException {
        try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
            for (Path f : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                Matcher m = Pattern.compile("\\.col\\(\"([^\"]+)\"").matcher(Files.readString(f));
                while (m.find()) {
                    assertThat(Lang.ENGLISH).as(f.toString()).containsKey(m.group(1));
                }
            }
        }
    }

    @Test
    void messagesFollowTheLanguage() {
        System.setProperty("ksmc.lang", "en");
        assertThat(run("context", "use", "x").err()).contains("error: unknown context: x");
        assertThat(run("context", "list").out()).contains("SERVER");
        System.setProperty("ksmc.lang", "fr");
        assertThat(run("context", "use", "x").err()).contains("erreur : contexte inconnu : x");
    }
}
