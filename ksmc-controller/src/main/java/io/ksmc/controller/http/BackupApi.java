package io.ksmc.controller.http;

import io.fabric8.kubernetes.client.KubernetesClient;
import io.javalin.config.RoutesConfig;
import io.javalin.http.Context;
import io.ksmc.api.model.CloudService;
import io.ksmc.controller.auth.Permissions;
import io.ksmc.controller.backup.BackupException;
import io.ksmc.controller.backup.BackupManager;
import io.ksmc.wire.manifest.BackupRequest;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Sauvegardes des services statiques. Lister, télécharger et supprimer marchent aussi pour un service supprimé, dont
 * les sauvegardes sont conservées.
 */
public final class BackupApi implements HttpRoutes {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(BackupApi.class);
    private final KubernetesClient client;
    private final String namespace;
    private final BackupManager backups;
    private final AuditLog audit;

    private io.ksmc.controller.backup.VolumeSnapshots snapshots;

    public BackupApi withSnapshots(io.ksmc.controller.backup.VolumeSnapshots snapshots) {
        this.snapshots = snapshots;
        return this;
    }

    public BackupApi(KubernetesClient client, String namespace, BackupManager backups, AuditLog audit) {
        this.client = client;
        this.namespace = namespace;
        this.backups = backups;
        this.audit = audit;
    }

    @Override
    public void register(RoutesConfig routes) {
        String base = "/api/v1/services/{name}/backups";
        routes.get(base, this::list);
        routes.post(base, this::create);
        routes.get(base + "/{id}", this::download);
        routes.delete(base + "/{id}", this::delete);
        routes.post(base + "/{id}/restore", this::restore);
        String snaps = "/api/v1/services/{name}/snapshots";
        routes.get(snaps, this::listSnapshots);
        routes.post(snaps, this::takeSnapshot);
        routes.delete(snaps + "/{snapshot}", this::deleteSnapshot);
        routes.post(snaps + "/{snapshot}/restore", this::restoreSnapshot);
    }

    private static String snapshot(Context ctx) {
        String s = ctx.pathParam("snapshot");
        if (!s.matches(io.ksmc.controller.backup.VolumeSnapshots.NAME_PATTERN)) {
            throw ApiException.badRequest("nom de snapshot invalide : " + s);
        }
        return s;
    }

    private void listSnapshots(Context ctx) {
        ApiSupport.require(ctx, Permissions.SERVICE_READ);
        String name = name(ctx);
        CloudService svc = requireService(name);
        List<Map<String, Object>> out = new ArrayList<>();
        for (var s : snapshots.list(namespace, name)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", s.name());
            m.put("created", s.created() == null ? null : s.created().toString());
            m.put("ready", s.ready());
            m.put("restoreSize", s.restoreSize());
            m.put("type", s.manual() ? "manual" : "scheduled");
            if (s.error() != null) {
                m.put("error", s.error());
            }
            out.add(m);
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("service", name);
        Map<String, String> a = svc.getMetadata().getAnnotations();
        String restoring = a == null ? null : a.get(io.ksmc.api.model.Ksmc.ANNOTATION_RESTORE_SNAPSHOT);
        body.put("restoring", restoring == null ? null : restoring.substring(0, restoring.lastIndexOf('@') < 0 ? restoring.length() : restoring.lastIndexOf('@')));
        body.put("snapshots", out);
        ctx.json(body);
    }

    /** Pris en arrière-plan (suspension des écritures, puis le stockage) : résultat dans les événements du service. */
    private void takeSnapshot(Context ctx) {
        ApiAuthenticator.Principal p = ApiSupport.require(ctx, Permissions.SERVICE_BACKUP);
        String name = name(ctx);
        CloudService svc = requireService(name);
        if (!svc.getSpec().staticService) {
            throw new ApiException(409, "NotStatic", "volume snapshots need a static service");
        }
        Thread.ofVirtual().name("ksmc-snapshot-" + name).start(() -> {
            try {
                String taken = snapshots.take(svc, true);
                audit.record(p.name(), "services.snapshot.create", name + "/" + taken, "ok", null);
            } catch (BackupException | RuntimeException e) {
                audit.record(p.name(), "services.snapshot.create", name, "error", e.getMessage());
                LOG.warn("Snapshot manuel de {} : {}", name, e.getMessage());
            }
        });
        ctx.status(202).json(Map.of("service", name));
    }

    private void deleteSnapshot(Context ctx) throws Exception {
        ApiAuthenticator.Principal p = ApiSupport.require(ctx, Permissions.SERVICE_BACKUP);
        String name = name(ctx);
        String snapshot = snapshot(ctx);
        audited(p, "snapshot.delete", name + "/" + snapshot, () -> snapshots.delete(namespace, name, snapshot));
        ctx.status(204);
    }

    private void restoreSnapshot(Context ctx) throws Exception {
        ApiAuthenticator.Principal p = ApiSupport.require(ctx, Permissions.SERVICE_BACKUP);
        String name = name(ctx);
        String snapshot = snapshot(ctx);
        CloudService svc = requireService(name);
        audited(p, "snapshot.restore", name + "/" + snapshot, () -> snapshots.restore(svc, snapshot));
        ctx.status(202).json(Map.of("service", name, "snapshot", snapshot));
    }

    private static String name(Context ctx) {
        String name = ctx.pathParam("name");
        if (!name.matches("[a-z0-9]([a-z0-9.-]*[a-z0-9])?")) {
            throw ApiException.badRequest("nom de service invalide : " + name);
        }
        return name;
    }

    private static String id(Context ctx) {
        String id = ctx.pathParam("id");
        if (!id.matches(BackupRequest.ID_PATTERN)) {
            throw ApiException.badRequest("identifiant de sauvegarde invalide : " + id);
        }
        return id;
    }

    private CloudService service(String name) {
        return client.resources(CloudService.class).inNamespace(namespace).withName(name).get();
    }

    private CloudService requireService(String name) {
        CloudService svc = service(name);
        if (svc == null) {
            throw ApiException.notFound("services/" + name + " introuvable");
        }
        return svc;
    }

    private interface Action {
        void run() throws BackupException, IOException;
    }

    private void audited(ApiAuthenticator.Principal p, String verb, String target, Action action) throws IOException {
        try {
            action.run();
        } catch (BackupException e) {
            audit.record(p.name(), "services.backup." + verb, target, "error", e.code());
            throw new ApiException(e.status(), e.code(), e.getMessage());
        }
        audit.record(p.name(), "services.backup." + verb, target, "ok", null);
    }

    private void list(Context ctx) throws Exception {
        ApiSupport.require(ctx, Permissions.SERVICE_READ);
        String name = name(ctx);
        List<BackupManager.Info> found = backups.list(namespace, name);
        if (found.isEmpty()) {
            requireService(name);
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (BackupManager.Info b : found) {
            out.add(view(b));
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("service", name);
        body.put("restoring", backups.restoringId(namespace, name));
        body.put("backups", out);
        ctx.json(body);
    }

    static Map<String, Object> view(BackupManager.Info b) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", b.id());
        m.put("created", b.created().toString());
        m.put("size", b.size());
        m.put("type", b.manual() ? "manual" : "scheduled");
        if (b.base() != null) {
            m.put("base", b.base());
        }
        if (b.offsite() != null) {
            m.put("offsite", b.offsite());
        }
        return m;
    }

    private void create(Context ctx) throws Exception {
        ApiAuthenticator.Principal p = ApiSupport.require(ctx, Permissions.SERVICE_BACKUP);
        String name = name(ctx);
        CloudService svc = requireService(name);
        String[] id = new String[1];
        audited(p, "create", name, () -> id[0] = backups.request(svc, true));
        ctx.status(202).json(Map.of("service", name, "id", id[0]));
    }

    private void download(Context ctx) throws Exception {
        ApiAuthenticator.Principal p = ApiSupport.require(ctx, Permissions.SERVICE_BACKUP);
        String name = name(ctx);
        String id = id(ctx);
        InputStream in = backups.open(namespace, name, id)
                .orElseThrow(() -> ApiException.notFound("sauvegarde introuvable : " + name + "/" + id));
        audit.record(p.name(), "services.backup.download", name + "/" + id, "ok", null);
        long size = backups.size(namespace, name, id);
        if (size >= 0) {
            ctx.header("Content-Length", String.valueOf(size));
        }
        ctx.header("Content-Disposition", "attachment; filename=\"" + name + "-" + id + ".zip\"");
        ctx.contentType("application/zip").result(in);
    }

    private void delete(Context ctx) throws Exception {
        ApiAuthenticator.Principal p = ApiSupport.require(ctx, Permissions.SERVICE_BACKUP);
        String name = name(ctx);
        String id = id(ctx);
        audited(p, "delete", name + "/" + id, () -> backups.delete(namespace, name, id));
        ctx.status(204);
    }

    private void restore(Context ctx) throws Exception {
        ApiAuthenticator.Principal p = ApiSupport.require(ctx, Permissions.SERVICE_BACKUP);
        String name = name(ctx);
        String id = id(ctx);
        CloudService svc = requireService(name);
        audited(p, "restore", name + "/" + id, () -> backups.restore(svc, id));
        ctx.status(202).json(Map.of("service", name, "id", id));
    }
}
