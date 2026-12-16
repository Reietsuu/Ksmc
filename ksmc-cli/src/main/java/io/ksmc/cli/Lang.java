package io.ksmc.cli;

import com.fasterxml.jackson.core.type.TypeReference;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.ResourceBundle;
import java.util.stream.Stream;
import picocli.CommandLine;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Model.OptionSpec;
import picocli.CommandLine.Model.PositionalParamSpec;

/**
 * Langue de la CLI : {@code KSMC_LANG} ({@code fr} ou {@code en}), sinon celle du système, anglais si ce n'est pas le français.
 * Les textes d'aide et les en-têtes sont écrits en français dans le code et traduits par {@code en.json} ; les messages par {@link #tr}.
 */
public final class Lang {
    static final Map<String, String> ENGLISH = load();

    private Lang() {
    }

    static boolean french() {
        String chosen = System.getProperty("ksmc.lang", System.getenv("KSMC_LANG"));
        return chosen != null && !chosen.isBlank() ? chosen.startsWith("fr")
                : Stream.of("LC_ALL", "LC_MESSAGES", "LANG").map(System::getenv).filter(v -> v != null && !v.isEmpty()).findFirst()
                        .orElse(System.getProperty("user.language", "en")).startsWith("fr");
    }

    /** Le texte dans la langue courante. */
    public static String tr(String fr, String en) {
        return french() ? fr : en;
    }

    /** Traduction d'un texte fixe du catalogue ; inchangé s'il n'y est pas (ex. descriptions fournies par un module). */
    static String text(String fr) {
        return french() ? fr : ENGLISH.getOrDefault(fr, fr);
    }

    /** Traduit l'aide d'une commande et de ses sous-commandes : picocli lit les textes dans un {@link ResourceBundle} par commande. */
    static void apply(CommandLine cl) {
        CommandSpec spec = cl.getCommandSpec();
        Map<String, String> texts = new HashMap<>();
        ENGLISH.keySet().forEach(k -> texts.put(k, text(k))); // libellés ${bundle:NOM}
        put(texts, "usage.description", spec.usageMessage().description());
        Bundle bundle = new Bundle(texts);
        spec.resourceBundle(bundle);
        for (OptionSpec o : spec.options()) {
            put(texts, o.longestName().replaceFirst("^-+", ""), o.description());
        }
        for (PositionalParamSpec p : spec.positionalParameters()) {
            put(texts, p.paramLabel() + "[" + p.index() + "]", p.description());
        }
        spec.resourceBundle(new Bundle(texts)); // picocli relève les clés à cet appel
        cl.getSubcommands().values().stream().distinct().forEach(Lang::apply);
    }

    private static void put(Map<String, String> texts, String key, String[] description) {
        for (int i = 0; i < description.length; i++) {
            texts.put(key + "." + i, text(description[i]));
        }
    }

    private static Map<String, String> load() {
        try (InputStream in = Lang.class.getResourceAsStream("en.json")) {
            return Api.JSON.readValue(in, new TypeReference<Map<String, String>>() { });
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static final class Bundle extends ResourceBundle {
        private final Map<String, String> texts;

        Bundle(Map<String, String> texts) {
            this.texts = texts;
        }

        @Override
        protected Object handleGetObject(String key) {
            return texts.get(key);
        }

        @Override
        public Enumeration<String> getKeys() {
            return Collections.enumeration(List.copyOf(texts.keySet()));
        }
    }
}
