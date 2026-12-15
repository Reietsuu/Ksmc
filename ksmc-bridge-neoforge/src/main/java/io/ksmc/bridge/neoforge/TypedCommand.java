package io.ksmc.bridge.neoforge;

import com.mojang.brigadier.ParseResults;
import net.minecraft.commands.CommandSourceStack;
import net.neoforged.neoforge.event.CommandEvent;

/**
 * Commande tapée et sa source. NeoForge 26.4 a changé le type rendu par {@code getParseResults()} : l'appeler directement ferait échouer
 * toutes les commandes du serveur, d'où la réflexion.
 */
record TypedCommand(CommandSourceStack source, String text) {

    /** {@code null} si cette version de NeoForge n'est pas reconnue. */
    static TypedCommand of(CommandEvent event) {
        try {
            Object parsed = CommandEvent.class.getMethod("getParseResults").invoke(event);
            if (parsed instanceof ParseResults<?> results) {
                return results.getContext().getSource() instanceof CommandSourceStack source
                        ? new TypedCommand(source, results.getReader().getString()) : null;
            }
            return new TypedCommand((CommandSourceStack) CommandEvent.class.getMethod("getExecutionContext").invoke(event),
                    (String) parsed.getClass().getMethod("commandString").invoke(parsed));
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }
}
