package io.ksmc.controller.backup;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.fabric8.kubernetes.api.model.HasMetadata;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientException;
import io.ksmc.api.model.KsmcModule;
import io.ksmc.api.model.ServiceGroup;
import io.ksmc.api.model.ServiceTask;
import io.ksmc.api.model.ServiceTemplate;
import io.ksmc.api.model.SoftwareDefinition;
import io.ksmc.api.spi.ArtifactStorage;
import io.ksmc.controller.storage.MirroredStorage;
import io.ksmc.controller.template.ZipArchives;
import io.ksmc.wire.manifest.BackupRequest;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Sauvegardes du réseau : templates, données des modules et ressources Ksmc (tasks, groupes...), dans {@code backups/_network/<id>.zip}. Les
 * mondes des services statiques ont les leurs ({@link BackupManager}).
 *
 * <p>Une restauration est préparée à côté des données, puis appliquée au démarrage suivant du controller, avant que quoi que ce soit ne les
 * lise. Interrompue, elle reprend.
 */
public final class NetworkBackups {
    private static final Logger LOG = LoggerFactory.getLogger(NetworkBackups.class);

    /** Opération en cours ou dernière terminée ; {@code error} vaut {@code null} si elle a réussi ou continue. */
    public record Operation(String type, String id, boolean running, String error) {
    }

    static final String FOLDER = BackupManager.PREFIX + "_network/";
    static final String MANIFEST = "ksmc-backup.json";
    static final List<String> DATA = List.of("templates", "module-data");
    /** Dans l'ordre de restauration : une task vient après ce qu'elle utilise. */
    static final List<Class<? extends HasMetadata>> KINDS = List.of(SoftwareDefinition.class, ServiceTemplate.class, ServiceGroup.class,
            KsmcModule.class, ServiceTask.class);
    private static final String STAGING = "restore-partial";
    private static final String READY = "restore-ready";
    private static final String TMP_SUFFIX = ".ksmc-tmp"; // effacé au démarrage par FileArtifactStorage
    private static final DateTimeFormatter ID_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");
    private static final ObjectMapper JSON = new ObjectMapper();

    private final KubernetesClient client;
    private final String namespace;
    private final ArtifactStorage storage;
    private final Path dataDir;
    private final Consumer<Boolean> results;
    private final Runnable restart;
    private final Executor executor;
    private final Clock clock;
    private Operation operation;

    /**
     * @param results appelé à la fin de chaque sauvegarde ({@code true} = réussie), pour les métriques
     * @param restart redémarre le controller, pour appliquer une restauration prête
     */
    public NetworkBackups(KubernetesClient client, String namespace, ArtifactStorage storage, Path dataDir, Consumer<Boolean> results,
            Runnable restart, Executor executor, Clock clock) {
        this.client = client;
        this.namespace = namespace;
        this.storage = storage;
        this.dataDir = dataDir;
        this.results = results;
        this.restart = restart;
        this.executor = executor;
        this.clock = clock;
    }

    private interface Task {
        void run() throws IOException;
    }

    private static String file(String id) {
        if (!id.matches(BackupRequest.ID_PATTERN)) {
            throw new IllegalArgumentException("invalid backup id: " + id);
        }
        return FOLDER + id + ".zip";
    }

    public synchronized Operation operation() {
        return operation;
    }

    private synchronized void begin(String type, String id) throws BackupException {
        if (operation != null && operation.running()) {
            throw new BackupException(409, "BackupRunning", "déjà en cours : " + operation.type() + " " + operation.id());
        }
        operation = new Operation(type, id, true, null);
    }

    private synchronized void end(String error) {
        operation = new Operation(operation.type(), operation.id(), false, error);
    }

    private void background(Task task, Runnable success, Consumer<String> failure) {
        executor.execute(() -> {
            try {
                task.run();
                end(null);
                success.run();
            } catch (IOException | RuntimeException e) {
                String message = e.getMessage() == null ? e.toString() : e.getMessage();
                end(message);
                failure.accept(message);
            }
        });
    }

    // ---- Sauvegarde ----------------------------------------------------------------------------

    /** Lance une sauvegarde ; renvoie son identifiant. {@code keep} : nombre de planifiées à garder. */
    public String create(boolean manual, int keep) throws BackupException, IOException {
        String id = newId(manual);
        begin("backup", id);
        background(() -> {
            save(id);
            if (!manual) {
                prune(keep);
            }
        }, () -> {
            LOG.info("Sauvegarde du réseau {} terminée", id);
            results.accept(true);
        }, error -> {
            LOG.warn("Sauvegarde du réseau {} en échec : {}", id, error);
            results.accept(false);
        });
        return id;
    }

    private String newId(boolean manual) throws IOException {
        Instant stamp = clock.instant();
        while (true) {
            String id = ID_FORMAT.format(LocalDateTime.ofInstant(stamp, ZoneOffset.UTC)) + (manual ? BackupManager.MANUAL_SUFFIX : "");
            if (!storage.exists(file(id))) {
                return id;
            }
            stamp = stamp.plusSeconds(1);
        }
    }

    private void save(String id) throws IOException {
        Path tmp = Files.createTempFile(dataDir, "network", TMP_SUFFIX);
        try {
            try (OutputStream out = Files.newOutputStream(tmp); ZipOutputStream zip = new ZipOutputStream(out)) {
                entry(zip, MANIFEST, JSON.writeValueAsBytes(Map.of("version", 1, "namespace", namespace, "created", clock.instant().toString())));
                for (Class<? extends HasMetadata> kind : KINDS) {
                    for (HasMetadata r : client.resources(kind).inNamespace(namespace).list().getItems()) {
                        if (r.getMetadata().getDeletionTimestamp() == null) {
                            entry(zip, "resources/" + kind.getSimpleName() + "/" + r.getMetadata().getName() + ".json",
                                    JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(clean(r)));
                        }
                    }
                }
                for (String folder : DATA) {
                    if (folder.equals("templates") && !(storage instanceof io.ksmc.controller.storage.FileArtifactStorage)) {
                        addStored(zip, folder + "/"); // stockage S3 : remis sur le volume à la restauration, puis renvoyé au démarrage
                    } else {
                        addFiles(zip, dataDir.resolve(folder), folder);
                    }
                }
            }
            try (InputStream in = Files.newInputStream(tmp)) {
                storage.write(file(id), in);
            }
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    private static void entry(ZipOutputStream zip, String name, byte[] content) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content);
        zip.closeEntry();
    }

    private void addStored(ZipOutputStream zip, String prefix) throws IOException {
        for (String key : storage.list(prefix)) {
            Optional<InputStream> in = storage.open(key);
            if (in.isEmpty()) {
                continue; // supprimé entre-temps
            }
            try (InputStream content = in.get()) {
                zip.putNextEntry(new ZipEntry(key));
                content.transferTo(zip);
                zip.closeEntry();
            }
        }
    }

    private static void addFiles(ZipOutputStream zip, Path dir, String name) throws IOException {
        if (!Files.isDirectory(dir)) {
            return;
        }
        List<Path> files;
        try (Stream<Path> walk = Files.walk(dir)) {
            files = walk.filter(Files::isRegularFile).sorted().toList();
        }
        for (Path f : files) {
            String file = f.getFileName().toString();
            if (file.endsWith(TMP_SUFFIX) || file.endsWith(".tmp")) {
                continue; // écriture en cours
            }
            try (InputStream in = Files.newInputStream(f)) {
                zip.putNextEntry(new ZipEntry(name + "/" + dir.relativize(f).toString().replace('\\', '/')));
                in.transferTo(zip);
                zip.closeEntry();
            } catch (NoSuchFileException e) {
                // supprimé entre-temps
            }
        }
    }

    /** Ressource sans ce que le cluster d'origine y a ajouté. */
    private static ObjectNode clean(HasMetadata r) {
        ObjectNode in = JSON.valueToTree(r);
        ObjectNode out = JSON.createObjectNode();
        out.set("apiVersion", in.get("apiVersion"));
        out.set("kind", in.get("kind"));
        ObjectNode metadata = out.putObject("metadata");
        metadata.put("name", r.getMetadata().getName());
        if (in.at("/metadata/labels").isObject()) {
            metadata.set("labels", in.at("/metadata/labels"));
        }
        if (in.at("/metadata/annotations") instanceof ObjectNode annotations) {
            annotations.remove("kubectl.kubernetes.io/last-applied-configuration");
            metadata.set("annotations", annotations);
        }
        out.set("spec", in.get("spec"));
        return out;
    }

    private void prune(int keep) throws IOException {
        List<BackupManager.Info> scheduled = list().stream().filter(b -> !b.manual()).toList();
        for (BackupManager.Info old : scheduled.subList(Math.min(keep, scheduled.size()), scheduled.size())) {
            storage.delete(file(old.id()));
        }
    }

    // ---- Historique ----------------------------------------------------------------------------

    /** De la plus récente à la plus ancienne. */
    public List<BackupManager.Info> list() throws IOException {
        List<BackupManager.Info> out = new ArrayList<>();
        for (Map.Entry<String, Long> f : storage.sizes(FOLDER).entrySet()) {
            String key = f.getKey();
            String id = key.endsWith(".zip") ? key.substring(FOLDER.length(), key.length() - ".zip".length()) : "";
            if (id.matches(BackupRequest.ID_PATTERN)) {
                Instant created = LocalDateTime.parse(id.substring(0, 15), ID_FORMAT).toInstant(ZoneOffset.UTC);
                out.add(new BackupManager.Info(id, created, f.getValue(), id.endsWith(BackupManager.MANUAL_SUFFIX), null,
                        storage instanceof MirroredStorage m ? m.isCopied(key) : null));
            }
        }
        out.sort(Comparator.comparing(BackupManager.Info::created).reversed());
        return List.copyOf(out);
    }

    public Optional<InputStream> open(String id) throws IOException {
        return storage.open(file(id));
    }

    public long size(String id) throws IOException {
        return storage.size(file(id));
    }

    public void delete(String id) throws BackupException, IOException {
        requireExisting(id);
        Operation current = operation();
        if (current != null && current.running() && current.id().equals(id)) {
            throw new BackupException(409, "BackupRunning", id + " est en cours d'utilisation");
        }
        try {
            storage.delete(file(id));
        } catch (IOException e) {
            throw new BackupException(503, "StorageUnavailable", "suppression incomplète, à refaire : " + e.getMessage());
        }
    }

    private void requireExisting(String id) throws BackupException, IOException {
        if (!storage.exists(file(id))) {
            throw new BackupException(404, "NotFound", "sauvegarde introuvable : " + id);
        }
    }

    /** Ajoute une archive téléchargée auparavant ; refusée si ce n'est pas une sauvegarde du réseau. */
    public String upload(InputStream content) throws BackupException, IOException {
        Path tmp = Files.createTempFile(dataDir, "upload", TMP_SUFFIX);
        try {
            Files.copy(content, tmp, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(tmp.toFile())) {
                ZipEntry manifest = zip.getEntry(MANIFEST);
                if (manifest == null) {
                    throw new BackupException(400, "NotANetworkBackup", "ce fichier n'est pas une sauvegarde du réseau");
                }
            } catch (java.util.zip.ZipException e) {
                throw new BackupException(400, "NotANetworkBackup", "archive illisible : " + e.getMessage());
            }
            String id = newId(true);
            try (InputStream in = Files.newInputStream(tmp)) {
                storage.write(file(id), in);
            }
            return id;
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    // ---- Restauration --------------------------------------------------------------------------

    /** Sauvegarde l'état actuel, prépare les fichiers de {@code id}, puis redémarre le controller pour les appliquer. */
    public void restore(String id) throws BackupException, IOException {
        requireExisting(id);
        String before = newId(true);
        begin("restore", id);
        background(() -> {
            save(before);
            Path staging = dataDir.resolve(STAGING);
            ZipArchives.deleteRecursively(staging);
            for (String folder : DATA) {
                Files.createDirectories(staging.resolve(folder));
            }
            try (InputStream in = open(id).orElseThrow(() -> new IOException("sauvegarde introuvable : " + id))) {
                ZipArchives.extract(in, staging);
            }
            JsonNode manifest = Files.exists(staging.resolve(MANIFEST)) ? JSON.readTree(staging.resolve(MANIFEST).toFile()) : null;
            if (manifest == null || manifest.path("version").asInt() != 1) {
                ZipArchives.deleteRecursively(staging);
                throw new IOException("archive d'une version inconnue ou incomplète");
            }
            ZipArchives.deleteRecursively(dataDir.resolve(READY));
            Files.move(staging, dataDir.resolve(READY));
        }, () -> {
            LOG.info("Restauration de {} prête (état précédent : {}), redémarrage du controller", id, before);
            restart.run();
        }, error -> LOG.warn("Restauration de {} en échec, rien n'a été modifié : {}", id, error));
    }

    /**
     * Applique une restauration prête. À appeler au démarrage, avant d'ouvrir le stockage et les modules. Une API Kubernetes indisponible lève
     * une exception : tout est repris au démarrage suivant.
     */
    public static void applyPending(KubernetesClient client, String namespace, Path dataDir) throws IOException {
        Path ready = dataDir.resolve(READY);
        if (!Files.isDirectory(ready)) {
            return;
        }
        LOG.info("Restauration du réseau en cours");
        for (String folder : DATA) {
            Path source = ready.resolve(folder);
            if (Files.isDirectory(source)) { // absent : déjà remplacé avant une interruption
                ZipArchives.deleteRecursively(dataDir.resolve(folder));
                Files.move(source, dataDir.resolve(folder));
            }
        }
        for (Class<? extends HasMetadata> kind : KINDS) {
            Path folder = ready.resolve("resources").resolve(kind.getSimpleName());
            if (Files.isDirectory(folder)) {
                List<Path> files;
                try (Stream<Path> list = Files.list(folder)) {
                    files = list.sorted().toList();
                }
                for (Path f : files) {
                    apply(client, namespace, kind, f);
                }
            }
        }
        ZipArchives.deleteRecursively(ready);
        LOG.info("Restauration du réseau terminée");
    }

    private static <T extends HasMetadata> void apply(KubernetesClient client, String namespace, Class<T> kind, Path file) throws IOException {
        T saved = JSON.readValue(file.toFile(), kind);
        String name = kind.getSimpleName() + "/" + saved.getMetadata().getName();
        try {
            var target = client.resources(kind).inNamespace(namespace).withName(saved.getMetadata().getName());
            T current = target.get();
            if (current != null) {
                Map<String, Object> patch = new LinkedHashMap<>();
                patch.put("op", "replace");
                patch.put("path", "/spec");
                patch.put("value", JSON.readTree(file.toFile()).get("spec"));
                target.patch(io.fabric8.kubernetes.client.dsl.base.PatchContext.of(io.fabric8.kubernetes.client.dsl.base.PatchType.JSON),
                        JSON.writeValueAsString(List.of(patch)));
            } else if (isHelm(saved)) {
                // la créer ici empêcherait Helm de la gérer ensuite
                LOG.warn("{} non restauré : à activer dans les valeurs du chart", name);
            } else {
                saved.getMetadata().setNamespace(namespace);
                client.resource(saved).inNamespace(namespace).create();
            }
        } catch (KubernetesClientException e) {
            if (e.getCode() < 400 || e.getCode() >= 500 || e.getCode() == 429) {
                throw e;
            }
            LOG.warn("{} non restauré : {}", name, e.getMessage());
        }
    }

    private static boolean isHelm(HasMetadata r) {
        return r.getMetadata().getLabels() != null && "Helm".equals(r.getMetadata().getLabels().get("app.kubernetes.io/managed-by"));
    }
}
