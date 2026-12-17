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
import java.io.ByteArrayInputStream;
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
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Sauvegardes des services statiques : demande au wrapper, réception de l'archive, rétention et restauration. Les
 * archives sont dans le stockage du controller ({@code backups/<ns>/<service>/}), seule source de la liste :
 * {@code <id>.zip} pour une complète, {@code <id>.<n>-<id de la complète>.zip} pour une incrémentale.
 */
public final class BackupManager {
    private static final Logger LOG = LoggerFactory.getLogger(BackupManager.class);

    /** Envoi d'une commande au wrapper d'un service ; renvoie sa réponse. */
    @FunctionalInterface
    public interface Commands {
        String send(String service, String command);
    }

    /**
     * Sauvegarde enregistrée. {@code size} : place occupée. {@code base} : complète dont dépend une incrémentale, sinon {@code null}.
     * {@code offsite} : copiée hors du cluster ; {@code null} si aucune copie n'est configurée.
     */
    public record Info(String id, Instant created, long size, boolean manual, String base, Boolean offsite) {
    }

    /** Fichier d'une sauvegarde ; {@code rank} : rang d'une incrémentale depuis sa complète. */
    private record Stored(String key, String id, String base, int rank) {
    }

    static final String PREFIX = "backups/";
    static final String MANUAL_SUFFIX = "-manual";
    /** Délai pour commencer l'envoi (le wrapper attend au plus 60 s la fin des écritures). */
    static final Duration START_TIMEOUT = Duration.ofMinutes(5);
    static final Duration TOTAL_TIMEOUT = Duration.ofHours(2);
    private static final Pattern FILE = Pattern.compile(
            "(" + BackupRequest.ID_PATTERN + ")(?:\\.(\\d{1,6})-(" + BackupRequest.ID_PATTERN + "))?\\.zip");
    private static final DateTimeFormatter ID_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    /** Sauvegarde demandée au wrapper et pas encore terminée. */
    private record Pending(CloudService service, String id, int keep, int fullEvery, Instant since,
            AtomicBoolean receiving) {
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

    private static String checked(String id) {
        if (!id.matches(BackupRequest.ID_PATTERN)) {
            throw new IllegalArgumentException("invalid backup id: " + id);
        }
        return id;
    }

    private static String file(String ns, String service, String id) {
        return folder(ns, service) + checked(id) + ".zip";
    }

    /** Empreintes des fichiers d'une complète, pour les incrémentales suivantes. */
    private static String sums(String ns, String service, String id) {
        return folder(ns, service) + checked(id) + ".sums.json";
    }

    /** Sauvegardes présentes, de la plus récente à la plus ancienne. */
    private List<Stored> stored(String ns, String service) throws IOException {
        String folder = folder(ns, service);
        List<Stored> out = new ArrayList<>();
        for (String key : storage.list(folder)) {
            Matcher m = key.startsWith(folder) ? FILE.matcher(key.substring(folder.length())) : null;
            if (m != null && m.matches()) {
                out.add(new Stored(key, m.group(1), m.group(4), m.group(3) == null ? 0 : Integer.parseInt(m.group(3))));
            }
        }
        out.sort(Comparator.comparing((Stored s) -> created(s.id())).reversed());
        return out;
    }

    private Optional<Stored> find(String ns, String service, String id) throws IOException {
        checked(id);
        return stored(ns, service).stream().filter(s -> s.id().equals(id)).findFirst();
    }

    private static Instant created(String id) {
        return LocalDateTime.parse(id.substring(0, 15), ID_FORMAT).toInstant(ZoneOffset.UTC);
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
        } while (find(ns, name, request.id).isPresent());

        Pending p = new Pending(svc, request.id, config.map(c -> c.keep).orElse(Integer.MAX_VALUE),
                manual ? 1 : config.map(c -> c.fullEvery).orElse(1), now, new AtomicBoolean());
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
        boolean full;
        try {
            full = !writeIncremental(p, ns, name, content);
            if (full) {
                storage.write(file(ns, name, id), content);
            }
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
        if (full && p.fullEvery() > 1) {
            // après la réponse : le serveur reprend ses écritures sans attendre
            Thread.ofVirtual().name("ksmc-backup-sums").start(() -> writeSums(ns, name, id));
        }
        return true;
    }

    /** Enregistre seulement ce qui a changé depuis la dernière complète ; {@code false}, sans rien lire, si une complète est due. */
    private boolean writeIncremental(Pending p, String ns, String name, InputStream content) throws IOException {
        if (p.fullEvery() <= 1) {
            return false;
        }
        List<Stored> all = stored(ns, name);
        Stored base = all.stream().filter(s -> s.base() == null && !s.id().endsWith(MANUAL_SUFFIX)).findFirst().orElse(null);
        if (base == null) {
            return false;
        }
        int rank = 1 + all.stream().filter(s -> base.id().equals(s.base())).mapToInt(Stored::rank).max().orElse(0);
        if (rank >= p.fullEvery()) {
            return false;
        }
        Map<String, String> sums;
        try {
            Optional<InputStream> in = storage.open(sums(ns, name, base.id()));
            if (in.isEmpty()) {
                return false;
            }
            sums = IncrementalArchives.readSums(in.get());
        } catch (IOException e) {
            LOG.warn("Empreintes de {}/{} illisibles, sauvegarde complète : {}", name, base.id(), e.toString());
            return false;
        }
        try (InputStream reduced = IncrementalArchives.reduce(content, sums)) {
            storage.write(folder(ns, name) + p.id() + "." + rank + "-" + base.id() + ".zip", reduced);
        }
        return true;
    }

    private void writeSums(String ns, String name, String id) {
        String file = file(ns, name, id);
        String target = sums(ns, name, id);
        try {
            Optional<InputStream> in = storage.open(file);
            if (in.isEmpty()) {
                return;
            }
            storage.write(target, new ByteArrayInputStream(IncrementalArchives.sums(in.get())));
            if (!storage.exists(file)) { // supprimée entre-temps
                storage.delete(target);
            }
        } catch (IOException | RuntimeException e) {
            LOG.warn("Empreintes de {}/{} non calculées, la prochaine sauvegarde sera complète : {}", name, id, e.toString());
        }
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
        List<Stored> scheduled = stored(ns, name).stream().filter(b -> !b.id().endsWith(MANUAL_SUFFIX)).toList();
        String restoring = restoringId(ns, name);
        Set<String> needed = new HashSet<>();
        // De la plus récente à la plus ancienne : une complète est toujours vue après les incrémentales qui en dépendent.
        for (int i = 0; i < scheduled.size(); i++) {
            Stored b = scheduled.get(i);
            if (i < keep || b.id().equals(restoring) || needed.contains(b.id())) {
                if (b.base() != null) {
                    needed.add(b.base());
                }
            } else {
                remove(ns, name, b);
            }
        }
    }

    private void remove(String ns, String name, Stored b) throws IOException {
        storage.delete(b.key());
        if (b.base() == null && !b.id().endsWith(MANUAL_SUFFIX)) {
            storage.delete(sums(ns, name, b.id()));
        }
    }

    // ---- Historique ----------------------------------------------------------------------------

    /** Sauvegardes d'un service, de la plus récente à la plus ancienne. */
    public List<Info> list(String ns, String name) throws IOException {
        List<Info> out = new ArrayList<>();
        for (Stored b : stored(ns, name)) {
            out.add(new Info(b.id(), created(b.id()), storage.size(b.key()), b.id().endsWith(MANUAL_SUFFIX), b.base(),
                    storage instanceof MirroredStorage m ? m.isCopied(b.key()) : null));
        }
        return Collections.unmodifiableList(out);
    }

    /** Taille de l'archive rendue par {@link #open}, ou -1 si elle n'est pas connue d'avance (incrémentale). */
    public long size(String ns, String name, String id) throws IOException {
        Optional<Stored> b = find(ns, name, id);
        return b.isEmpty() || b.get().base() != null ? -1 : storage.size(b.get().key());
    }

    /** Archive entière d'une sauvegarde, recréée en flux si elle est incrémentale. */
    public Optional<InputStream> open(String ns, String name, String id) throws IOException {
        Optional<Stored> b = find(ns, name, id);
        if (b.isEmpty()) {
            return Optional.empty();
        }
        Optional<InputStream> in = storage.open(b.get().key());
        if (in.isEmpty() || b.get().base() == null) {
            return in;
        }
        return Optional.of(IncrementalArchives.merge(in.get(), () -> storage.open(file(ns, name, b.get().base()))));
    }

    public void delete(String ns, String name, String id) throws BackupException, IOException {
        Stored b = requireExisting(ns, name, id);
        List<Stored> dependents = stored(ns, name).stream().filter(s -> id.equals(s.base())).toList();
        String restoring = restoringId(ns, name);
        if (id.equals(restoring)) {
            throw new BackupException(409, "RestorePending", "restauration de " + id + " en attente");
        }
        if (!dependents.isEmpty()) {
            throw new BackupException(409, "BackupInUse", id + " est nécessaire à " + dependents.size()
                    + " sauvegarde(s) incrémentale(s), à supprimer d'abord : "
                    + String.join(", ", dependents.stream().map(Stored::id).toList()));
        }
        try {
            remove(ns, name, b);
        } catch (IOException e) {
            throw new BackupException(503, "StorageUnavailable", "suppression incomplète, à refaire : " + e.getMessage());
        }
    }

    /** Fin d'une copie hors du cluster. */
    public void copied(String key, String error) {
        String[] parts = key.split("/"); // backups/<ns>/<service>/<id>.zip
        if (parts.length != 4 || !parts[3].endsWith(".zip")) {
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
        String id = parts[3].substring(0, parts[3].indexOf('.'));
        if (error == null) {
            events.normal(svc, "BackupCopied", id);
        } else {
            events.warning(svc, "BackupCopyFailed", id + ": " + error);
        }
    }

    private Stored requireExisting(String ns, String name, String id) throws BackupException, IOException {
        return find(ns, name, id).orElseThrow(
                () -> new BackupException(404, "NotFound", "sauvegarde introuvable : " + name + "/" + id));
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
