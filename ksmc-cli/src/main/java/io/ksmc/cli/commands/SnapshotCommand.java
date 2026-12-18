package io.ksmc.cli.commands;

import io.ksmc.cli.Api;
import io.ksmc.cli.BaseCommand;
import io.ksmc.cli.Lang;
import io.ksmc.cli.Output;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Parameters;

@Command(name = "snapshot", description = "Snapshots CSI du volume des services statiques", subcommands = {SnapshotCommand.ListCmd.class,
        SnapshotCommand.Create.class, SnapshotCommand.Restore.class, SnapshotCommand.Delete.class})
public final class SnapshotCommand extends BaseCommand {

    @Override
    protected void run() {
        spec.commandLine().usage(out());
    }

    abstract static class Action extends BaseCommand {
        @Parameters(index = "0", paramLabel = "${bundle:SERVICE}")
        String name;

        String path() {
            return "/api/v1/services/" + Api.encode(name) + "/snapshots";
        }
    }

    abstract static class OneSnapshot extends Action {
        @Parameters(index = "1", paramLabel = "${bundle:SNAPSHOT}", description = "Nom donné par « list »")
        String snapshot;

        @Override
        String path() {
            return super.path() + "/" + Api.encode(snapshot);
        }
    }

    @Command(name = "list", description = "Lister, du plus récent au plus ancien")
    public static final class ListCmd extends Action {
        @Mixin
        Output output;

        @Override
        protected void run() {
            output.list(out(), items(api().get(path()).path("snapshots")), new Output.Columns()
                    .name(n -> n.path("name").asText()).col("SNAPSHOT", "/name").col("TYPE", "/type")
                    .col("PRÊT", n -> n.path("ready").asBoolean() ? Lang.tr("oui", "yes") : n.has("error") ? n.path("error").asText() : Lang.tr("non", "no"))
                    .col("TAILLE", n -> n.path("restoreSize").asText("-")).col("ÂGE", n -> Output.age(n.path("created"))));
        }
    }

    @Command(name = "create", description = "Prendre un snapshot maintenant (les écritures du serveur sont suspendues le temps de le prendre)")
    public static final class Create extends Action {
        @Override
        protected void run() {
            api().post(path(), null);
            out().println(Lang.tr(name + " : snapshot demandé (voir « snapshot list » et les événements du service)",
                    name + ": snapshot requested (see \"snapshot list\" and the service events)"));
        }
    }

    @Command(name = "restore", description = "Restaurer : le service s'arrête, son volume est recréé depuis le snapshot, puis il redémarre")
    public static final class Restore extends OneSnapshot {
        @Override
        protected void run() {
            api().post(path() + "/restore", null);
            out().println(Lang.tr(name + " : restauration de " + snapshot + " demandée", name + ": restore of " + snapshot + " requested"));
        }
    }

    @Command(name = "delete", description = "Supprimer un snapshot")
    public static final class Delete extends OneSnapshot {
        @Override
        protected void run() {
            api().delete(path());
            out().println(Lang.tr("snapshot " + snapshot + " supprimé", "snapshot " + snapshot + " deleted"));
        }
    }
}
