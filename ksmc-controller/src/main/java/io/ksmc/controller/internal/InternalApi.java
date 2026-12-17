package io.ksmc.controller.internal;

import io.fabric8.kubernetes.api.model.Pod;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.javalin.config.RoutesConfig;
import io.javalin.http.Context;
import io.javalin.http.ForbiddenResponse;
import io.javalin.http.NotFoundResponse;
import io.javalin.http.UnauthorizedResponse;
import io.ksmc.api.model.Ksmc;
import io.ksmc.api.spi.ArtifactStorage;
import io.ksmc.controller.backup.BackupManager;
import io.ksmc.controller.http.HttpRoutes;
import io.ksmc.controller.service.RetryLaterException;
import io.ksmc.controller.service.ServiceFailureException;
import io.ksmc.controller.template.StorageTemplateSource;
import io.ksmc.controller.template.ZipArchives;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

/**
 * API interne ({@code /internal/v1}) utilisée par les Pods gérés par Ksmc : manifest de préparation,
 * téléchargement des fichiers, dépôt d'artefacts construits et sauvegarde vers un template.
 */
public final class InternalApi implements HttpRoutes {
    /** ServiceAccount des Pods de services. */
    public static final String SERVICE_SA = "ksmc-service";
    /** ServiceAccount des Jobs de construction (BuildTools, installeurs). */
    public static final String BUILDER_SA = "ksmc-builder";
    /** Préfixes du stockage téléchargeables par les Pods. */
    private static final List<String> READABLE = List.of("cache/", "artifacts/");

    private final PodAuthenticator auth;
    private final KubernetesClient client;
    private final ArtifactStorage storage;
    private final ManifestProvider manifests;
    private final String bridgesDir;
    private final BackupManager backups;

    public InternalApi(PodAuthenticator auth, KubernetesClient client, ArtifactStorage storage, ManifestProvider manifests) {
        this(auth, client, storage, manifests, "/opt/ksmc/bridges", null);
    }

    public InternalApi(PodAuthenticator auth, KubernetesClient client, ArtifactStorage storage, ManifestProvider manifests,
            String bridgesDir, BackupManager backups) {
        this.auth = auth;
        this.client = client;
        this.storage = storage;
        this.manifests = manifests;
        this.bridgesDir = bridgesDir;
        this.backups = backups;
    }

    @Override
    public void register(RoutesConfig routes) {
        routes.get("/internal/v1/services/{ns}/{name}/manifest", this::manifest);
        routes.get("/internal/v1/files/<key>", this::download);
        routes.put("/internal/v1/artifacts/<key>", this::uploadArtifact);
        routes.put("/internal/v1/services/{ns}/{name}/deploy", this::deploy);
        routes.get("/internal/v1/bridges/{file}", this::bridge);
        if (backups != null) {
            routes.put("/internal/v1/services/{ns}/{name}/backups/{id}", this::receiveBackup);
            routes.put("/internal/v1/services/{ns}/{name}/backups/{id}/error", this::backupFailed);
            routes.get("/internal/v1/services/{ns}/{name}/restore", this::restoreArchive);
            routes.put("/internal/v1/services/{ns}/{name}/restored", this::restored);
        }
    }

    /** JAR d'un bridge embarqué dans l'image du controller. */
    private void bridge(Context ctx) throws Exception {
        identity(ctx);
        String file = ctx.pathParam("file");
        if (!file.matches("ksmc-bridge-[a-z]+\\.jar")) {
            throw new NotFoundResponse();
        }
        Path jar = Path.of(bridgesDir, file);
        if (!Files.isRegularFile(jar)) {
            throw new NotFoundResponse();
        }
        ctx.header("Content-Length", String.valueOf(Files.size(jar)));
        ctx.contentType("application/java-archive").result(Files.newInputStream(jar));
    }

    private PodIdentity identity(Context ctx) {
        String header = ctx.header("Authorization");
        String token = header != null && header.startsWith("Bearer ") ? header.substring(7) : null;
        return auth.authenticate(token).orElseThrow(UnauthorizedResponse::new);
    }

    /** Pod du service de {@code ns} auquel appartient {@code id}. */
    public static Optional<Pod> servicePod(KubernetesClient client, PodIdentity id, String ns) {
        if (!id.namespace().equals(ns) || !id.serviceAccount().equals(SERVICE_SA)) {
            return Optional.empty();
        }
        return Optional.ofNullable(client.pods().inNamespace(ns).withName(id.podName()).get())
                .filter(p -> p.getMetadata().getLabels() != null
                        && p.getMetadata().getLabels().get(Ksmc.LABEL_SERVICE) != null);
    }

    /** Vérifie que l'appelant est le Pod du service {@code ns/name}. */
    private void requireServicePod(Context ctx, String ns, String name) {
        Pod pod = servicePod(client, identity(ctx), ns).orElseThrow(ForbiddenResponse::new);
        if (!name.equals(pod.getMetadata().getLabels().get(Ksmc.LABEL_SERVICE))) {
            throw new ForbiddenResponse();
        }
    }

    private void manifest(Context ctx) throws Exception {
        String ns = ctx.pathParam("ns");
        String name = ctx.pathParam("name");
        requireServicePod(ctx, ns, name);
        try {
            ctx.json(manifests.manifest(ns, name).orElseThrow(NotFoundResponse::new));
        } catch (RetryLaterException e) {
            // Logiciel en cours de téléchargement/construction : le wrapper réessaie.
            ctx.status(503).header("Retry-After", String.valueOf(e.seconds())).result(e.getMessage());
        } catch (ServiceFailureException e) {
            ctx.status(409).result(e.reason() + ": " + e.getMessage());
        }
    }

    private void download(Context ctx) throws Exception {
        PodIdentity id = identity(ctx);
        String key = ArtifactStorage.normalize(ctx.pathParam("key"));
        boolean readable = READABLE.stream().anyMatch(key::startsWith);
        // Les archives de templates sont rangées par namespace : un Pod ne lit que celles de son namespace.
        boolean otherNamespace = key.startsWith("cache/templates/") && !key.startsWith("cache/templates/" + id.namespace() + "/");
        if (!readable || otherNamespace) {
            throw new ForbiddenResponse();
        }
        Optional<InputStream> in = storage.open(key);
        if (in.isEmpty()) {
            throw new NotFoundResponse();
        }
        ctx.header("Content-Length", String.valueOf(storage.size(key)));
        ctx.contentType("application/octet-stream").result(in.get());
    }

    private void uploadArtifact(Context ctx) throws Exception {
        PodIdentity id = identity(ctx);
        if (!id.serviceAccount().equals(BUILDER_SA)) {
            throw new ForbiddenResponse();
        }
        String key = ArtifactStorage.normalize(ctx.pathParam("key"));
        storage.write("artifacts/" + key, ctx.bodyInputStream());
        ctx.status(204);
    }

    /** Archive d'une sauvegarde demandée par le controller ; toute autre est refusée. */
    private void receiveBackup(Context ctx) throws Exception {
        String ns = ctx.pathParam("ns");
        String name = ctx.pathParam("name");
        requireServicePod(ctx, ns, name);
        boolean expected = backups.receive(ns, name, ctx.pathParam("id"), ctx.bodyInputStream());
        ctx.status(expected ? 204 : 409);
        if (!expected) {
            ctx.result("no such backup was requested");
        }
    }

    private void backupFailed(Context ctx) throws Exception {
        String ns = ctx.pathParam("ns");
        String name = ctx.pathParam("name");
        requireServicePod(ctx, ns, name);
        backups.failed(ns, name, ctx.pathParam("id"), shortText(ctx));
        ctx.status(204);
    }

    /** Archive de la restauration en attente du service, et seulement celle-là. */
    private void restoreArchive(Context ctx) throws Exception {
        String ns = ctx.pathParam("ns");
        String name = ctx.pathParam("name");
        requireServicePod(ctx, ns, name);
        String id = backups.restoringId(ns, name);
        Optional<InputStream> in = id == null ? Optional.empty() : backups.open(ns, name, id);
        if (in.isEmpty()) {
            throw new NotFoundResponse();
        }
        long size = backups.size(ns, name, id);
        if (size >= 0) {
            ctx.header("Content-Length", String.valueOf(size));
        }
        ctx.contentType("application/zip").result(in.get());
    }

    private void restored(Context ctx) throws Exception {
        String ns = ctx.pathParam("ns");
        String name = ctx.pathParam("name");
        requireServicePod(ctx, ns, name);
        backups.restored(ns, name, shortText(ctx));
        ctx.status(204);
    }

    /** Court texte envoyé par un Pod, tronqué : il finit dans un événement Kubernetes. */
    private static String shortText(Context ctx) throws Exception {
        return new String(ctx.bodyInputStream().readNBytes(500), java.nio.charset.StandardCharsets.UTF_8).trim();
    }

    /** Remplace le contenu du template {@code storage} indiqué par l'archive ZIP envoyée par le service. */
    private void deploy(Context ctx) throws Exception {
        String ns = ctx.pathParam("ns");
        String name = ctx.pathParam("name");
        requireServicePod(ctx, ns, name);
        String template = ArtifactStorage.normalize(ctx.queryParam("template"));
        String prefix = StorageTemplateSource.PREFIX + template + "/";
        Path tmp = Files.createTempDirectory("ksmc-deploy");
        try {
            ZipArchives.extract(ctx.bodyInputStream(), tmp);
            storage.delete(prefix);
            try (var files = Files.walk(tmp)) {
                for (Path f : files.filter(Files::isRegularFile).toList()) {
                    try (InputStream in = Files.newInputStream(f)) {
                        storage.write(prefix + tmp.relativize(f).toString().replace('\\', '/'), in);
                    }
                }
            }
        } finally {
            ZipArchives.deleteRecursively(tmp);
        }
        ctx.status(204);
    }
}
