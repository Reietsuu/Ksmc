package io.ksmc.controller.http;

import io.javalin.config.RoutesConfig;
import io.javalin.http.Context;
import io.ksmc.controller.auth.Permissions;
import io.ksmc.controller.backup.BackupException;
import io.ksmc.controller.backup.BackupManager;
import io.ksmc.controller.backup.NetworkBackups;
import io.ksmc.wire.manifest.BackupRequest;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Sauvegardes du réseau (templates, données des modules, ressources). Elles contiennent des secrets : une seule permission, pour tout. */
public final class NetworkBackupApi implements HttpRoutes {
    private final NetworkBackups backups;
    private final AuditLog audit;

    public NetworkBackupApi(NetworkBackups backups, AuditLog audit) {
        this.backups = backups;
        this.audit = audit;
    }

    @Override
    public void register(RoutesConfig routes) {
        String base = "/api/v1/backups";
        routes.get(base, this::list);
        routes.post(base, this::create);
        routes.post(base + "/upload", this::upload);
        routes.get(base + "/{id}", this::download);
        routes.delete(base + "/{id}", this::delete);
        routes.post(base + "/{id}/restore", this::restore);
    }

    private static String id(Context ctx) {
        String id = ctx.pathParam("id");
        if (!id.matches(BackupRequest.ID_PATTERN)) {
            throw ApiException.badRequest("identifiant de sauvegarde invalide : " + id);
        }
        return id;
    }

    private interface Action {
        String run() throws BackupException, IOException;
    }

    /** {@code action} renvoie l'identifiant concerné. */
    private String audited(Context ctx, String verb, String target, Action action) throws IOException {
        ApiAuthenticator.Principal p = ApiSupport.require(ctx, Permissions.NETWORK_BACKUP);
        try {
            String id = action.run();
            audit.record(p.name(), "backups." + verb, id, "ok", null);
            return id;
        } catch (BackupException e) {
            audit.record(p.name(), "backups." + verb, target, "error", e.code());
            throw new ApiException(e.status(), e.code(), e.getMessage());
        }
    }

    private void list(Context ctx) throws Exception {
        ApiSupport.require(ctx, Permissions.NETWORK_BACKUP);
        List<Map<String, Object>> out = new ArrayList<>();
        for (BackupManager.Info b : backups.list()) {
            out.add(BackupApi.view(b));
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("operation", backups.operation());
        body.put("backups", out);
        ctx.json(body);
    }

    private void create(Context ctx) throws Exception {
        ctx.status(202).json(Map.of("id", audited(ctx, "create", "", () -> backups.create(true, Integer.MAX_VALUE))));
    }

    private void upload(Context ctx) throws Exception {
        ctx.status(201).json(Map.of("id", audited(ctx, "upload", "", () -> backups.upload(ctx.bodyInputStream()))));
    }

    private void download(Context ctx) throws Exception {
        ApiAuthenticator.Principal p = ApiSupport.require(ctx, Permissions.NETWORK_BACKUP);
        String id = id(ctx);
        InputStream in = backups.open(id).orElseThrow(() -> ApiException.notFound("sauvegarde introuvable : " + id));
        audit.record(p.name(), "backups.download", id, "ok", null);
        ctx.header("Content-Length", String.valueOf(backups.size(id)));
        ctx.header("Content-Disposition", "attachment; filename=\"ksmc-" + id + ".zip\"");
        ctx.contentType("application/zip").result(in);
    }

    private void delete(Context ctx) throws Exception {
        ApiSupport.require(ctx, Permissions.NETWORK_BACKUP);
        String id = id(ctx);
        audited(ctx, "delete", id, () -> {
            backups.delete(id);
            return id;
        });
        ctx.status(204);
    }

    private void restore(Context ctx) throws Exception {
        ApiSupport.require(ctx, Permissions.NETWORK_BACKUP);
        String id = id(ctx);
        audited(ctx, "restore", id, () -> {
            backups.restore(id);
            return id;
        });
        ctx.status(202).json(Map.of("id", id));
    }
}
