package io.ksmc.controller.http;

import io.fabric8.kubernetes.client.KubernetesClient;
import io.javalin.config.RoutesConfig;
import io.javalin.http.Context;
import io.ksmc.api.model.SoftwareDefinition;
import io.ksmc.api.spi.ArtifactStorage;
import io.ksmc.api.spi.SoftwareResolver;
import io.ksmc.controller.auth.Permissions;
import io.ksmc.controller.software.SoftwareCatalog;
import io.ksmc.controller.software.UploadResolver;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Artefacts des logiciels :
 * <ul>
 *   <li>{@code GET /api/v1/software/{name}/uploads} : JAR envoyés (résolveur {@code upload}) ;</li>
 *   <li>{@code PUT|DELETE /api/v1/software/{name}/uploads/{version}} : envoyer (corps brut) ou supprimer un JAR ;</li>
 *   <li>{@code POST /api/v1/software/{name}/rebuild/{version}} : oublier l'artefact en cache pour qu'il soit reconstruit
 *       (ou retéléchargé) au prochain démarrage d'un service.</li>
 * </ul>
 */
public final class SoftwareArtifactsApi implements HttpRoutes {
    private final KubernetesClient client;
    private final String namespace;
    private final ArtifactStorage storage;
    private final SoftwareCatalog catalog;
    private final AuditLog audit;

    public SoftwareArtifactsApi(KubernetesClient client, String namespace, ArtifactStorage storage, SoftwareCatalog catalog,
            AuditLog audit) {
        this.client = client;
        this.namespace = namespace;
        this.storage = storage;
        this.catalog = catalog;
        this.audit = audit;
    }

    @Override
    public void register(RoutesConfig routes) {
        routes.get("/api/v1/software/{name}/uploads", this::list);
        routes.put("/api/v1/software/{name}/uploads/{version}", this::upload);
        routes.delete("/api/v1/software/{name}/uploads/{version}", this::remove);
        routes.post("/api/v1/software/{name}/rebuild/{version}", this::rebuild);
    }

    private SoftwareDefinition definition(String name) {
        SoftwareDefinition def = client.resources(SoftwareDefinition.class).inNamespace(namespace).withName(name).get();
        if (def == null) {
            throw ApiException.notFound("logiciel introuvable : " + name);
        }
        return def;
    }

    private SoftwareDefinition uploadDefinition(String name) {
        SoftwareDefinition def = definition(name);
        if (!UploadResolver.TYPE.equals(def.getSpec().resolver.type)) {
            throw new ApiException(409, "NotUploadable", "le logiciel " + name + " n'utilise pas le résolveur upload");
        }
        return def;
    }

    private static String version(Context ctx) {
        String v = ctx.pathParam("version");
        if (!UploadResolver.validVersion(v)) {
            throw new ApiException(400, "InvalidVersion", "version invalide : " + v);
        }
        return v;
    }

    private void list(Context ctx) throws IOException {
        ApiSupport.require(ctx, Permissions.SOFTWARE_READ);
        String name = ctx.pathParam("name");
        uploadDefinition(name);
        List<Map<String, Object>> out = new ArrayList<>();
        for (String v : UploadResolver.uploaded(storage, namespace, name)) {
            String key = "artifacts/" + UploadResolver.cacheKey(namespace, name, v);
            Map<String, Object> e = new LinkedHashMap<>();
            e.put("version", v);
            e.put("size", storage.size(key));
            e.put("uploadedAt", java.time.Instant.ofEpochMilli(storage.lastModified(key)).toString());
            out.add(e);
        }
        ctx.json(out);
    }

    private void upload(Context ctx) throws IOException {
        ApiAuthenticator.Principal p = ApiSupport.require(ctx, Permissions.SOFTWARE_WRITE);
        String name = ctx.pathParam("name");
        uploadDefinition(name);
        String v = version(ctx);
        String key = "artifacts/" + UploadResolver.cacheKey(namespace, name, v);
        boolean existed = storage.exists(key);
        storage.write(key, ctx.bodyInputStream());
        audit.record(p.name(), "software.upload", name + "@" + v, "ok", null);
        ctx.status(existed ? 204 : 201);
    }

    private void remove(Context ctx) throws IOException {
        ApiAuthenticator.Principal p = ApiSupport.require(ctx, Permissions.SOFTWARE_WRITE);
        String name = ctx.pathParam("name");
        uploadDefinition(name);
        String v = version(ctx);
        String key = "artifacts/" + UploadResolver.cacheKey(namespace, name, v);
        if (!storage.exists(key)) {
            throw ApiException.notFound("version non envoyée : " + v);
        }
        storage.delete(key);
        audit.record(p.name(), "software.upload.delete", name + "@" + v, "ok", null);
        ctx.status(204);
    }

    private void rebuild(Context ctx) throws IOException {
        ApiAuthenticator.Principal p = ApiSupport.require(ctx, Permissions.SOFTWARE_WRITE);
        String name = ctx.pathParam("name");
        SoftwareDefinition def = definition(name);
        if (UploadResolver.TYPE.equals(def.getSpec().resolver.type)) {
            throw new ApiException(409, "NotBuildable", "un logiciel envoyé ne se reconstruit pas : renvoyer le JAR");
        }
        String requested = ctx.pathParam("version");
        var resolved = resolve(def, requested);
        String key = "artifacts/" + resolved.plan().cacheKey();
        boolean existed = storage.exists(key);
        storage.delete(key);
        if (resolved.plan() instanceof io.ksmc.api.spi.ArtifactPlan.BuildJob job) {
            // Un Job en échec attend son prochain essai : le retirer pour reconstruire tout de suite.
            client.batch().v1().jobs().inNamespace(namespace)
                    .withName(io.ksmc.controller.software.BuildJobRunner.jobName(job)).delete();
        }
        audit.record(p.name(), "software.rebuild", name + "@" + resolved.version(), "ok", null);
        ctx.status(202).json(Map.of("software", name, "version", resolved.version(), "forgotten", existed));
    }

    private io.ksmc.api.spi.ResolvedSoftware resolve(SoftwareDefinition def, String version) throws IOException {
        try {
            return catalog.resolve(def, version);
        } catch (SoftwareResolver.VersionNotFoundException e) {
            throw ApiException.notFound(e.getMessage());
        }
    }
}
