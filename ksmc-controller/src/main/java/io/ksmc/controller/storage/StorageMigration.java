package io.ksmc.controller.storage;

import io.ksmc.api.spi.ArtifactStorage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Passage du volume du controller à un stockage S3 principal. Les templates locaux (premier démarrage avec S3, ou restauration du
 * réseau) remplacent ceux du stockage ; les sauvegardes locales y sont recopiées en arrière-plan. Le cache des logiciels n'est pas
 * recopié : il se retélécharge.
 */
public final class StorageMigration {
    private static final Logger LOG = LoggerFactory.getLogger(StorageMigration.class);
    public static final String TEMPLATES = "templates";

    private StorageMigration() {
    }

    /**
     * Remplace les templates du stockage par le dossier local {@code templates}, s'il existe, puis supprime ce dossier.
     * Interrompu, le dossier reste et tout recommence au démarrage suivant.
     *
     * @return nombre de fichiers envoyés
     */
    public static int moveTemplates(Path dataDir, ArtifactStorage primary) throws IOException {
        Path local = dataDir.resolve(TEMPLATES);
        if (!Files.isDirectory(local)) {
            return 0;
        }
        List<Path> files = files(local);
        primary.delete(TEMPLATES + "/");
        for (Path f : files) {
            try (InputStream in = Files.newInputStream(f)) {
                primary.write(TEMPLATES + "/" + local.relativize(f).toString().replace('\\', '/'), in);
            }
        }
        deleteTree(local);
        LOG.info("Templates du volume envoyés au stockage S3 : {} fichier(s)", files.size());
        return files.size();
    }

    /** Recopie les clés locales {@code prefix} absentes du stockage, puis les supprime du volume. */
    public static int copyMissing(FileArtifactStorage local, ArtifactStorage primary, String prefix) throws IOException {
        int copied = 0;
        for (String key : local.list(prefix)) {
            if (!primary.exists(key) || primary.size(key) != local.size(key)) {
                try (InputStream in = local.open(key).orElseThrow()) {
                    primary.write(key, in);
                }
                copied++;
            }
            local.delete(key);
        }
        if (copied > 0) {
            LOG.info("{} fichier(s) {} recopié(s) du volume vers le stockage S3", copied, prefix);
        }
        return copied;
    }

    private static List<Path> files(Path dir) throws IOException {
        try (Stream<Path> walk = Files.walk(dir)) {
            return walk.filter(Files::isRegularFile).filter(f -> !f.getFileName().toString().endsWith(".ksmc-tmp")).sorted().toList();
        }
    }

    private static void deleteTree(Path dir) throws IOException {
        try (Stream<Path> walk = Files.walk(dir)) {
            for (Path p : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        }
    }
}
