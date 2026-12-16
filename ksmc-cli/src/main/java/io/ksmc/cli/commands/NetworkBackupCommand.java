package io.ksmc.cli.commands;

import com.fasterxml.jackson.databind.JsonNode;
import io.ksmc.cli.Api;
import io.ksmc.cli.BaseCommand;
import io.ksmc.cli.CliException;
import io.ksmc.cli.Lang;
import io.ksmc.cli.Output;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

@Command(name = "backup", description = "Sauvegardes du réseau : templates, données des modules, tasks, groupes",
        subcommands = {NetworkBackupCommand.ListCmd.class, NetworkBackupCommand.Create.class, NetworkBackupCommand.Download.class,
                NetworkBackupCommand.Upload.class, NetworkBackupCommand.Restore.class, NetworkBackupCommand.Delete.class})
public final class NetworkBackupCommand extends BaseCommand {
    private static final String PATH = "/api/v1/backups";

    @Override
    protected void run() {
        spec.commandLine().usage(out());
    }

    abstract static class OneBackup extends BaseCommand {
        @Parameters(index = "0", paramLabel = "${bundle:SAUVEGARDE}", description = "Identifiant donné par « list », ex. 20261214-030000")
        String id;

        String path() {
            return PATH + "/" + Api.encode(id);
        }
    }

    @Command(name = "list", description = "Lister, de la plus récente à la plus ancienne")
    public static final class ListCmd extends BaseCommand {
        @Mixin
        Output output;

        @Override
        protected void run() {
            JsonNode r = api().get(PATH);
            output.list(out(), items(r.path("backups")), BackupCommand.columns());
            JsonNode op = r.path("operation");
            if (op.path("running").asBoolean()) {
                err().println(Lang.tr("en cours : ", "running: ") + op.path("type").asText() + " " + op.path("id").asText());
            } else if (op.hasNonNull("error")) {
                err().println(Lang.tr("dernière opération en échec (" + op.path("id").asText() + ") : " + op.path("error").asText(), "last operation failed (" + op.path("id").asText() + "): " + op.path("error").asText()));
            }
        }
    }

    @Command(name = "create", description = "Sauvegarder maintenant")
    public static final class Create extends BaseCommand {
        @Override
        protected void run() {
            String id = api().post(PATH, null).path("id").asText();
            out().println(Lang.tr("sauvegarde " + id + " lancée", "backup " + id + " started"));
        }
    }

    @Command(name = "download", description = "Télécharger l'archive ZIP d'une sauvegarde (contient des secrets)")
    public static final class Download extends OneBackup {
        @Parameters(index = "1", paramLabel = "${bundle:FICHIER}", arity = "0..1", description = "Défaut : ksmc-<sauvegarde>.zip")
        Path dest;

        @Override
        protected void run() throws IOException {
            Path target = (dest == null ? Path.of("ksmc-" + id + ".zip") : dest).toAbsolutePath();
            BackupCommand.download(api(), path(), target);
            out().println(id + " → " + target);
        }
    }

    @Command(name = "upload", description = "Envoyer une archive téléchargée auparavant, pour la restaurer")
    public static final class Upload extends BaseCommand {
        @Parameters(index = "0", paramLabel = "${bundle:FICHIER}")
        Path file;

        @Override
        protected void run() {
            if (!Files.isRegularFile(file)) {
                throw CliException.usage(Lang.tr("fichier introuvable : " + file, "file not found: " + file));
            }
            String id = api().upload("POST", PATH + "/upload", file).path("id").asText();
            out().println(Lang.tr("sauvegarde " + id + " ajoutée", "backup " + id + " added"));
        }
    }

    @Command(name = "restore", description = "Restaurer : remplace templates, données des modules et ressources, puis redémarre le controller")
    public static final class Restore extends OneBackup {
        @Option(names = "--yes", description = "Confirmer")
        boolean yes;

        @Override
        protected void run() {
            if (!yes) {
                throw CliException.usage(Lang.tr("tous les templates et données des modules seront remplacés ; confirmer avec --yes", "all templates and module data will be replaced; confirm with --yes"));
            }
            api().post(path() + "/restore", null);
            out().println(Lang.tr("restauration de " + id + " lancée : l'état actuel est sauvegardé, puis le controller redémarre", "restore of " + id + " started: the current state is backed up, then the controller restarts"));
        }
    }

    @Command(name = "delete", description = "Supprimer une sauvegarde")
    public static final class Delete extends OneBackup {
        @Override
        protected void run() {
            api().delete(path());
            out().println(Lang.tr("sauvegarde " + id + " supprimée", "backup " + id + " deleted"));
        }
    }
}
