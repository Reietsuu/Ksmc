package io.ksmc.cli.commands;

import com.fasterxml.jackson.databind.JsonNode;
import io.ksmc.cli.Api;
import io.ksmc.cli.ApiErrors;
import io.ksmc.cli.BaseCommand;
import io.ksmc.cli.Lang;
import io.ksmc.cli.Output;
import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Parameters;

@Command(name = "backup", description = "Sauvegardes des services statiques", subcommands = {BackupCommand.ListCmd.class,
        BackupCommand.Create.class, BackupCommand.Download.class, BackupCommand.Restore.class, BackupCommand.Delete.class})
public final class BackupCommand extends BaseCommand {

    @Override
    protected void run() {
        spec.commandLine().usage(out());
    }

    static Output.Columns columns() {
        return new Output.Columns()
                .name(n -> n.path("id").asText()).col("SAUVEGARDE", "/id").col("TYPE", n -> n.has("base") ? "incremental" : n.path("type").asText())
                .col("TAILLE", "/size").col("COPIE", n -> n.has("offsite") ? n.path("offsite").asBoolean() ? Lang.tr("oui", "yes") : Lang.tr("en attente", "pending") : "-").col("ÂGE", n -> Output.age(n.path("created")));
    }

    static void download(Api api, String path, Path target) throws IOException {
        HttpResponse<InputStream> r = api.send("GET", path, null, Map.of());
        try (InputStream in = r.body()) {
            if (r.statusCode() >= 400) {
                throw ApiErrors.of(r.statusCode(), in.readAllBytes());
            }
            // Fichier temporaire : un téléchargement coupé ne laisse pas une archive tronquée sous le bon nom.
            Path tmp = Files.createTempFile(target.getParent(), "." + target.getFileName(), ".part");
            try {
                Files.copy(in, tmp, StandardCopyOption.REPLACE_EXISTING);
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            } finally {
                Files.deleteIfExists(tmp);
            }
        }
    }

    abstract static class Action extends BaseCommand {
        @Parameters(index = "0", paramLabel = "${bundle:SERVICE}")
        String name;

        String path() {
            return "/api/v1/services/" + Api.encode(name) + "/backups";
        }
    }

    abstract static class OneBackup extends Action {
        @Parameters(index = "1", paramLabel = "${bundle:SAUVEGARDE}", description = "Identifiant donné par « list », ex. 20261214-030000")
        String id;

        @Override
        String path() {
            return super.path() + "/" + Api.encode(id);
        }
    }

    @Command(name = "list", description = "Lister, de la plus récente à la plus ancienne")
    public static final class ListCmd extends Action {
        @Mixin
        Output output;

        @Override
        protected void run() {
            output.list(out(), items(api().get(path()).path("backups")), columns());
        }
    }

    @Command(name = "create", description = "Sauvegarder maintenant, sans arrêter le service")
    public static final class Create extends Action {
        @Override
        protected void run() {
            JsonNode r = api().post(path(), null);
            out().println(Lang.tr(name + " : sauvegarde " + r.path("id").asText() + " lancée", name + ": backup " + r.path("id").asText() + " started"));
        }
    }

    @Command(name = "download", description = "Télécharger l'archive ZIP d'une sauvegarde")
    public static final class Download extends OneBackup {
        @Parameters(index = "2", paramLabel = "${bundle:FICHIER}", arity = "0..1", description = "Défaut : <service>-<sauvegarde>.zip")
        Path dest;

        @Override
        protected void run() throws IOException {
            Path target = (dest == null ? Path.of(name + "-" + id + ".zip") : dest).toAbsolutePath();
            download(api(), path(), target);
            out().println(id + " → " + target);
        }
    }

    @Command(name = "restore", description = "Restaurer : le service redémarre avec les fichiers de la sauvegarde")
    public static final class Restore extends OneBackup {
        @Override
        protected void run() {
            api().post(path() + "/restore", null);
            out().println(Lang.tr(name + " : restauration de " + id + " demandée, le service redémarre", name + ": restore of " + id + " requested, the service restarts"));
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
