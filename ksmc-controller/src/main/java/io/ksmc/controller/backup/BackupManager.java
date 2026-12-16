package io.ksmc.controller.backup;

import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.dsl.base.PatchContext;
import io.fabric8.kubernetes.client.dsl.base.PatchType;
import io.ksmc.api.model.CloudService;
import io.ksmc.api.model.CloudServiceSpec;
import io.ksmc.api.model.CloudServiceStatus;
import io.ksmc.api.model.Ksmc;
import io.ksmc.api.model.ServiceTask;
import io.ksmc.api.model.ServiceTaskSpec;
import io.ksmc.api.spi.ArtifactStorage;
import io.ksmc.controller.reconciler.EventRecorder;
import io.ksmc.controller.storage.MirroredStorage;
import io.ksmc.wire.Wire;
import io.ksmc.wire.manifest.BackupRequest;
import io.ksmc.wire.manifest.ServiceManifest;
import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Sauvegardes des services statiques : demande au wrapper, réception de l'archive, rétention et restauration. Les
 * archives sont dans le stockage du controller ({@code backups/<ns>/<service>/<id>.zip}), seule source de la liste.
 */
public final class BackupManager {
    private static final Logger LOG = LoggerFactory.getLogger(BackupManager.class);

    /** Envoi d'une commande au wrapper d'un service ; renvoie sa réponse. */
    @FunctionalInterface
    public interface Commands {
        String send(String service, String command);
    }

    /** Sauvegarde enregistrée. {@code offsite} : copiée hors du cluster ; {@code null} si aucune copie n'est configurée. */
    public record Info(String id, Instant created, long size, boolean manual, Boolean offsite) {
    }

    static final String PREFIX = "backups/";
    static final String MANUAL_SUFFIX = "-manual";
    /** Délai pour commencer l'envoi (le wrapper attend au plus 60 s la fin des écritures). */
    static final Duration START_TIMEOUT = Duration.ofMinutes(5);
    static final Duration TOTAL_TIMEOUT = Duration.ofHours(2);
    private static final DateTimeFormatter ID_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    /** Sauvegarde demandée au wrapper et pas encore terminée. */
    private record Pending(CloudService service, String id, int keep, Instant since, AtomicBoolean receiving) {
        boolean manual() {
            return id.endsWith(MANUAL_SUFFIX);
        }
    }

    private final KubernetesClient client;
    private final ArtifactStorage storage;
    private final Commands commands;
    private final EventRecorder events;
    private final Consumer<Boolean> results;
    private final Clock clock;
    private final Map<String, Pending> pending = new ConcurrentHashMap<>();
    /** Copies en échec déjà signalées : un seul événement par panne. */
    private final Set<String> failedCopies = ConcurrentHashMap.newKeySet();

    /** @param results appelé à la fin de chaque sauvegarde ({@code true} = réussie), pour les métriques */
    public BackupManager(KubernetesClient client, ArtifactStorage storage, Commands commands, EventRecorder events,
            Consumer<Boolean> results, Clock clock) {
        this.client = client;
        this.storage = storage;
        this.commands = commands;
        this.events = events;
        this.results = results;
        this.clock = clock;
    }

    private static String key(String ns, String service) {
        return ns + "/" + service;
    }

    private static String folder(String ns, String service) {
        if (!service.matches("[a-z0-9]([a-z0-9.-]*[a-z0-9])?")) {
            throw new IllegalArgumentException("invalid service name: " + service);
        }
        return PREFIX + key(ns, service) + "/";
    }

    private static String file(String ns, String service, String id) {
        if (!id.matches(BackupRequest.ID_PATTERN)) {
            throw new IllegalArgumentException("invalid backup id: " + id);
        }
        return folder(ns, service) + id + ".zip";
    }

    // ---- Sauvegarde ----------------------------------------------------------------------------

    /** Demande une sauvegarde au wrapper ; renvoie son identifiant (elle apparaît dans la liste une fois reçue). */
    public String request(CloudService svc, boolean manual) throws BackupException, IOException {
        requireStatic(svc);
        String ns = svc.getMetadata().getNamespace();
        String name = svc.getMetadata().getName();
        if (svc.getStatus() == null || svc.getStatus().phase != CloudServiceStatus.Phase.Running) {
            throw new BackupException(409, "NotRunning", name + " n'est pas en marche");
        }
        Optional<ServiceTaskSpec.Backup> config = config(svc);
        BackupRequest request = new BackupRequest();
        config.ifPresent(c -> request.excludes.addAll(c.excludes));
        Instant now = clock.instant();
        Instant stamp = now;
        do {
            request.id = ID_FORMAT.format(LocalDateTime.ofInstant(stamp, ZoneOffset.UTC)) + (manual ? MANUAL_SUFFIX : "");
            stamp = stamp.plusSeconds(1);
        } while (storage.exists(file(ns, name, request.id)));

        Pending p = new Pending(svc, request.id, config.map(c -> c.keep).orElse(Integer.MAX_VALUE), now, new AtomicBoolean());
        if (pending.putIfAbsent(key(ns, name), p) != null) {
            throw new BackupException(409, "BackupRunning", "une sauvegarde de " + name + " est déjà en cours");
        }
        boolean accepted = false;
        try {
            String reply = commands.send(name, BackupRequest.COMMAND + Wire.toJson(request));
            if (reply != null && reply.startsWith("error")) {
                throw new BackupException(409, "CommandRejected", reply);
            }
            accepted = true;
        } catch (IllegalStateException e) {
            throw new BackupException(503, "Unavailable", e.getMessage());
        } finally {
            if (!accepted) {
                pending.remove(key(ns, name), p);
            }
        }
        return request.id;
    }

    /**
     * Enregistre l'archive envoyée par un service. Renvoie {@code false}, sans rien lire, si le controller n'a pas
     * demandé cette sauvegarde ou l'a déjà reçue : un service ne peut pas réécrire son historique.
     */
    public boolean receive(String ns, String name, String id, InputStream content) throws IOException {
        Pending p = pending.get(key(ns, name));
        if (p == null || !p.id().equals(id) || !p.receiving().compareAndSet(false, true)) {
            return false;
        }
        String file = file(ns, name, id);
        try {
            storage.write(file, content);
        } catch (IOException | RuntimeException e) {
            finish(p, "envoi interrompu ou stockage en erreur : " + e.getMessage());
            throw e;
        }
        finish(p, null);
        if (!p.manual()) {
            try {
                prune(ns, name, p.keep());
            } catch (IOException | RuntimeException e) {
                LOG.warn("Anciennes sauvegardes de {} non supprimées : {}", name, e.toString());
            }
        }
        return true;
    }

    /** Échec signalé par le wrapper. */
    public void failed(String ns, String name, String id, String reason) {
        Pending p = pending.get(key(ns, name));
        if (p != null && p.id().equals(id)) {
            finish(p, reason);
        }
    }

    private void finish(Pending p, String error) {
        String name = p.service().getMetadata().getName();
        // Une seule conclusion par demande (échec signalé par le wrapper et connexion coupée peuvent arriver ensemble).
        if (!pending.remove(key(p.service().getMetadata().getNamespace(), name), p)) {
            return;
        }
        if (error == null) {
            events.normal(p.service(), "BackupCompleted", p.id());
        } else {
            reportFailure(p.service(), p.id() + ": " + error);
            return;
        }
        results.accept(true);
    }

    void reportFailure(CloudService svc, String message) {
        LOG.warn("Sauvegarde de {} en échec : {}", svc.getMetadata().getName(), message);
        events.warning(svc, "BackupFailed", message);
        results.accept(false);
    }

    /** Abandonne les demandes restées sans réponse. */
    void expire() {
        Instant now = clock.instant();
        for (Pending p : pending.values()) {
            Duration age = Duration.between(p.since(), now);
            if (!p.receiving().get() && age.compareTo(START_TIMEOUT) > 0) {
                finish(p, "aucun envoi reçu (un service démarré avant la mise à jour de Ksmc doit être redémarré)");
            } else if (age.compareTo(TOTAL_TIMEOUT) > 0) {
                finish(p, "délai dépassé");
            }
        }
    }

    boolean isPending(CloudService svc) {
        return pending.containsKey(key(svc.getMetadata().getNamespace(), svc.getMetadata().getName()));
    }

    long scheduledInProgress() {
        return pending.values().stream().filter(p -> !p.manual()).count();
    }

    private void prune(String ns, String name, int keep) throws IOException {
        List<Info> scheduled = list(ns, name).stream().filter(b -> !b.manual()).toList();
        String restoring = restoringId(ns, name);
        for (Info old : scheduled.subList(Math.min(keep, scheduled.size()), scheduled.size())) {
            if (!old.id().equals(restoring)) {
                storage.delete(file(ns, name, old.id()));
            }
        }
    }

    // ---- Historique ----------------------------------------------------------------------------

    /** Sauvegardes d'un service, de la plus récente à la plus ancienne. */
    public List<Info> list(String ns, String name) throws IOException {
        String folder = folder(ns, name);
        List<Info> out = new ArrayList<>();
        for (String key : storage.list(folder)) {
            if (!key.startsWith(folder) || !key.endsWith(".zip")) {
                continue;
            }
            String id = key.substring(folder.length(), key.length() - ".zip".length());
            if (id.matches(BackupRequest.ID_PATTERN)) {
                Instant created = LocalDateTime.parse(id.substring(0, 15), ID_FORMAT).toInstant(ZoneOffset.UTC);
                out.add(new Info(id, created, storage.size(key), id.endsWith(MANUAL_SUFFIX),
                        storage instanceof MirroredStorage m ? m.isCopied(key) : null));
            }
        }
        out.sort(Comparator.comparing(Info::created).reversed());
        return Collections.unmodifiableList(out);
    }

    public long size(String ns, String name, String id) throws IOException {
        return storage.size(file(ns, name, id));
    }

    public Optional<InputStream> open(String ns, String name, String id) throws IOException {
        return storage.open(file(ns, name, id));
    }

    public void delete(String ns, String name, String id) throws BackupException, IOException {
        requireExisting(ns, name, id);
        if (id.equals(restoringId(ns, name))) {
            throw new BackupException(409, "RestorePending", "restauration de " + id + " en attente");
        }
        try {
            storage.delete(file(ns, name, id));
        } catch (IOException e) {
            throw new BackupException(503, "StorageUnavailable", "suppression incomplète, à refaire : " + e.getMessage());
        }
    }

    /** Fin d'une copie hors du cluster. */
    public void copied(String key, String error) {
        String[] parts = key.split("/"); // backups/<ns>/<service>/<id>.zip
        if (parts.length != 4) {
            return;
        }
        boolean report = error == null ? failedCopies.remove(key) : failedCopies.add(key);
        if (!report) {
            return;
        }
        CloudService svc = client.resources(CloudService.class).inNamespace(parts[1]).withName(parts[2]).get();
        if (svc == null) {
            return;
        }
        String id = parts[3].replace(".zip", "");
        if (error == null) {
            events.normal(svc, "BackupCopied", id);
        } else {
            events.warning(svc, "BackupCopyFailed", id + ": " + error);
        }
    }

    private void requireExisting(String ns, String name, String id) throws BackupException, IOException {
        if (!storage.exists(file(ns, name, id))) {
            throw new BackupException(404, "NotFound", "sauvegarde introuvable : " + name + "/" + id);
        }
    }

    // ---- Restauration --------------------------------------------------------------------------

    /**
     * Restaure une sauvegarde : le service redémarre et le wrapper remplace ses fichiers avant le lancement. Service
     * arrêté : appliqué à son prochain démarrage.
     */
    public void restore(CloudService svc, String id) throws BackupException, IOException {
        requireStatic(svc);
        String ns = svc.getMetadata().getNamespace();
        String name = svc.getMetadata().getName();
        requireExisting(ns, name, id);
        annotate(ns, name, id + "@" + clock.millis());
        if (svc.getSpec().desiredState != CloudServiceSpec.DesiredState.Stopped) {
            String pod = svc.getStatus() == null || svc.getStatus().podName == null ? name : svc.getStatus().podName;
            client.pods().inNamespace(ns).withName(pod).delete();
        }
        events.normal(svc, "RestoreRequested", id);
    }

    /** Restauration à inclure dans le manifest du service, ou {@code null}. */
    public ServiceManifest.Restore restoreFor(CloudService svc) {
        String request = annotation(svc);
        if (request == null || !svc.getSpec().staticService) {
            return null;
        }
        ServiceManifest.Restore r = new ServiceManifest.Restore();
        r.request = request;
        r.url = "/internal/v1/services/" + svc.getMetadata().getNamespace() + "/" + svc.getMetadata().getName() + "/restore";
        config(svc).ifPresent(c -> r.excludes.addAll(c.excludes));
        return r;
    }

    /** Identifiant de la sauvegarde dont la restauration est en attente, ou {@code null}. */
    public String restoringId(String ns, String name) {
        CloudService svc = client.resources(CloudService.class).inNamespace(ns).withName(name).get();
        String request = svc == null ? null : annotation(svc);
        return request == null ? null : request.substring(0, request.indexOf('@') < 0 ? request.length() : request.indexOf('@'));
    }

    /** Fin de restauration signalée par le wrapper ; ignorée si une autre demande l'a remplacée. */
    public void restored(String ns, String name, String request) {
        CloudService svc = client.resources(CloudService.class).inNamespace(ns).withName(name).get();
        if (svc != null && request.equals(annotation(svc))) {
            annotate(ns, name, null);
            events.normal(svc, "BackupRestored", request);
        }
    }

    private static String annotation(CloudService svc) {
        Map<String, String> a = svc.getMetadata().getAnnotations();
        return a == null ? null : a.get(Ksmc.ANNOTATION_RESTORE);
    }

    private void annotate(String ns, String name, String value) {
        Map<String, Object> annotations = new java.util.HashMap<>();
        annotations.put(Ksmc.ANNOTATION_RESTORE, value); // null = suppression (JSON merge patch)
        String patch;
        try {
            patch = new com.fasterxml.jackson.databind.ObjectMapper()
                    .writeValueAsString(Map.of("metadata", Map.of("annotations", annotations)));
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
        client.resources(CloudService.class).inNamespace(ns).withName(name)
                .patch(PatchContext.of(PatchType.JSON_MERGE), patch);
    }

    private static void requireStatic(CloudService svc) throws BackupException {
        if (!svc.getSpec().staticService) {
            throw new BackupException(409, "NotStatic", svc.getMetadata().getName()
                    + " n'est pas statique : ses fichiers sont recréés à chaque démarrage");
        }
    }

    /** Réglages de la task du service. */
    private Optional<ServiceTaskSpec.Backup> config(CloudService svc) {
        if (svc.getSpec().task == null) {
            return Optional.empty();
        }
        ServiceTask task = client.resources(ServiceTask.class).inNamespace(svc.getMetadata().getNamespace())
                .withName(svc.getSpec().task).get();
        return Optional.ofNullable(task == null ? null : task.getSpec().backup);
    }
}
