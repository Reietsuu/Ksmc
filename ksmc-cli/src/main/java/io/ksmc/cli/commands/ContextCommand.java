package io.ksmc.cli.commands;

import io.ksmc.cli.BaseCommand;
import io.ksmc.cli.CliException;
import io.ksmc.cli.Config;
import io.ksmc.cli.Lang;
import java.util.Map;
import picocli.CommandLine.Command;
import picocli.CommandLine.Parameters;

@Command(name = "context", description = "Contextes de connexion (~/.ksmc/config.yaml)",
        subcommands = {ContextCommand.ListCmd.class, ContextCommand.Use.class, ContextCommand.Current.class,
                ContextCommand.Delete.class})
public final class ContextCommand extends BaseCommand {

    @Override
    protected void run() {
        spec.commandLine().usage(out());
    }

    @Command(name = "list", aliases = "ls", description = "Lister les contextes")
    public static final class ListCmd extends BaseCommand {
        @Override
        protected void run() {
            Config c = main().config();
            out().printf("%-3s%-20s%-40s%s%n", "", Lang.tr("NOM", "NAME"), Lang.tr("SERVEUR", "SERVER"), Lang.tr("UTILISATEUR", "USER"));
            for (Map.Entry<String, Config.Context> e : c.contexts.entrySet()) {
                out().printf("%-3s%-20s%-40s%s%n", e.getKey().equals(c.current) ? "*" : "", e.getKey(),
                        e.getValue().server, e.getValue().user == null ? "" : e.getValue().user);
            }
        }
    }

    @Command(name = "use", description = "Changer de contexte courant")
    public static final class Use extends BaseCommand {
        @Parameters(paramLabel = "${bundle:NOM}")
        String name;

        @Override
        protected void run() throws Exception {
            Config c = main().config();
            if (!c.contexts.containsKey(name)) {
                throw CliException.usage(Lang.tr("contexte inconnu : " + name, "unknown context: " + name));
            }
            c.current = name;
            c.save();
            out().println(Lang.tr("contexte courant : " + name, "current context: " + name));
        }
    }

    @Command(name = "current", description = "Afficher le contexte courant")
    public static final class Current extends BaseCommand {
        @Override
        protected void run() {
            Config c = main().config();
            if (c.current == null) {
                throw CliException.usage(Lang.tr("aucun contexte", "no context"));
            }
            out().println(c.current);
        }
    }

    @Command(name = "delete", aliases = "rm", description = "Oublier un contexte (et ses jetons)")
    public static final class Delete extends BaseCommand {
        @Parameters(paramLabel = "${bundle:NOM}")
        String name;

        @Override
        protected void run() throws Exception {
            Config c = main().config();
            if (c.contexts.remove(name) == null) {
                throw CliException.usage(Lang.tr("contexte inconnu : " + name, "unknown context: " + name));
            }
            if (name.equals(c.current)) {
                c.current = c.contexts.isEmpty() ? null : c.contexts.keySet().iterator().next();
            }
            c.save();
            out().println(Lang.tr("contexte supprimé : " + name, "context deleted: " + name));
        }
    }
}
