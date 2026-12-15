package io.ksmc.api.module;

import java.util.List;

/**
 * Commande CLI déclarative : {@code ksmc <module> <name> args...} appelle {@code httpMethod} sur
 * {@code /api/v1/modules/<id>/<path>}, où {@code {arg}} dans le chemin est remplacé par l'argument du même nom ;
 * les autres arguments sont passés en paramètres de requête, sauf un argument {@link Argument#file fichier}, dont le contenu
 * (texte, décompressé s'il est en gzip) est le corps de la requête.
 */
public record CliCommand(String name, String description, List<Argument> args, String httpMethod, String path) {

    public CliCommand {
        args = args == null ? List.of() : List.copyOf(args);
    }

    public record Argument(String name, String description, boolean required, boolean file) {
        public Argument(String name, String description, boolean required) {
            this(name, description, required, false);
        }

        /** Fichier local, obligatoire, envoyé comme corps de la requête ; un seul par commande. */
        public static Argument file(String name, String description) {
            return new Argument(name, description, true, true);
        }
    }
}
