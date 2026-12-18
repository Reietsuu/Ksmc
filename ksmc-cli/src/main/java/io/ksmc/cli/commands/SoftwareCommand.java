package io.ksmc.cli.commands;

import com.fasterxml.jackson.databind.JsonNode;
import io.ksmc.cli.Api;
import io.ksmc.cli.BaseCommand;
import io.ksmc.cli.CliException;
import io.ksmc.cli.Lang;
import io.ksmc.cli.Output;
import java.nio.file.Files;
import java.nio.file.Path;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Parameters;

@Command(name = "software", description = "Logiciels (SoftwareDefinition)", subcommands = {ResourceGroup.ListCmd.class,
        ResourceGroup.GetCmd.class, ResourceGroup.ApplyCmd.class, ResourceGroup.EditCmd.class,
        ResourceGroup.DeleteCmd.class, SoftwareCommand.Upload.class, SoftwareCommand.Uploads.class,
        SoftwareCommand.RmUpload.class, SoftwareCommand.Rebuild.class})
public final class SoftwareCommand extends ResourceGroup {

    @Override
    protected String path() {
        return "software";
    }

    @Override
    protected Output.Columns columns() {
        return new Output.Columns().col("NOM", "/metadata/name").col("ENV", "/spec/environment")
                .col("FAMILLE", "/spec/family").col("RÉSOLVEUR", "/spec/resolver/type").col("DERNIÈRE", "/status/latest");
    }

    static String uploads(String name) {
        return "/api/v1/software/" + Api.encodePath(name) + "/uploads";
    }

    @Command(name = "upload", description = "Envoyer le JAR d'une version d'un logiciel de résolveur upload (remplace)")
    public static final class Upload extends BaseCommand {
        @Parameters(index = "0", paramLabel = "${bundle:NOM}")
        String name;
        @Parameters(index = "1", paramLabel = "${bundle:VERSION}")
        String version;
        @Parameters(index = "2", paramLabel = "${bundle:JAR}", description = "JAR local")
        Path jar;

        @Override
        protected void run() {
            if (!Files.isRegularFile(jar)) {
                throw CliException.usage(Lang.tr("fichier introuvable : " + jar, "file not found: " + jar));
            }
            api().upload("PUT", uploads(name) + "/" + Api.encodePath(version), jar);
            out().println(Lang.tr(name + " " + version + " envoyé", name + " " + version + " uploaded"));
        }
    }

    @Command(name = "uploads", description = "Lister les JAR envoyés d'un logiciel")
    public static final class Uploads extends BaseCommand {
        @Parameters(paramLabel = "${bundle:NOM}")
        String name;
        @Mixin
        Output output;

        @Override
        protected void run() {
            JsonNode list = api().get(uploads(name));
            output.list(out(), items(list), new Output.Columns().name(n -> n.path("version").asText())
                    .col("VERSION", "/version").col("TAILLE", "/size").col("ENVOYÉ", "/uploadedAt"));
        }
    }

    @Command(name = "rm-upload", description = "Supprimer le JAR envoyé d'une version")
    public static final class RmUpload extends BaseCommand {
        @Parameters(index = "0", paramLabel = "${bundle:NOM}")
        String name;
        @Parameters(index = "1", paramLabel = "${bundle:VERSION}")
        String version;

        @Override
        protected void run() {
            api().delete(uploads(name) + "/" + Api.encodePath(version));
            out().println(Lang.tr(name + " " + version + " supprimé", name + " " + version + " deleted"));
        }
    }

    @Command(name = "rebuild", description = "Reconstruire (ou retélécharger) une version au prochain démarrage d'un service")
    public static final class Rebuild extends BaseCommand {
        @Parameters(index = "0", paramLabel = "${bundle:NOM}")
        String name;
        @Parameters(index = "1", paramLabel = "${bundle:VERSION}", defaultValue = "latest", arity = "0..1")
        String version;

        @Override
        protected void run() {
            JsonNode r = api().post("/api/v1/software/" + Api.encodePath(name) + "/rebuild/" + Api.encodePath(version), null);
            String v = r.path("version").asText(version);
            out().println(Lang.tr(name + " " + v + " sera reconstruit au prochain service démarré",
                    name + " " + v + " will be rebuilt by the next started service"));
        }
    }
}
