package io.ksmc.controller.backup;

import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import io.fabric8.kubernetes.api.model.GenericKubernetesResourceBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.dsl.base.ResourceDefinitionContext;
import io.ksmc.api.model.CloudService;
import io.ksmc.api.model.CloudServiceStatus;
import io.ksmc.api.model.Ksmc;
import io.ksmc.api.model.ServiceTask;
import io.ksmc.api.model.ServiceTaskSpec;
import io.ksmc.controller.service.PodFactory;
import io.ksmc.controller.reconciler.EventRecorder;
import io.ksmc.wire.manifest.BackupRequest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Snapshots CSI du volume des services statiques ({@code spec.backup.volumeSnapshots}). Un service démarré suspend ses écritures
 * (wrapper : save-off, save-all flush) jusqu'à ce que le stockage ait pris le snapshot.
 */
public final class VolumeSnapshots {
    private static final Logger LOG = LoggerFactory.getLogger(VolumeSnapshots.class);
    public static final ResourceDefinitionContext CONTEXT = new ResourceDefinitionContext.Builder()
            .withGroup("snapshot.storage.k8s.io").withVersion("v1").withKind("VolumeSnapshot").withPlural("volumesnapshots")
            .withNamespaced(true).build();
    public static final String NAME_PATTERN = "[a-z0-9]([a-z0-9.-]{0,251}[a-z0-9])?";
    static final int FREEZE_SECONDS = 180;
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC);

    public record Info(String name, Instant created, boolean ready, String restoreSize, boolean manual, String error) {
    }

    private final KubernetesClient client;
    private final BackupManager.Commands commands;
    private final EventRecorder events;
    private final Clock clock;
    Duration poll = Duration.ofSeconds(2);
    Duration freezeTimeout = Duration.ofSeconds(90);
    Duration cutTimeout = Duration.ofSeconds(60);

    public VolumeSnapshots(KubernetesClient client, BackupManager.Commands commands, EventRecorder events, Clock clock) {
        this.client = client;
        this.commands = commands;
        this.events = events;
        this.clock = clock;
    }

    /** Réglages des snapshots de la task du service, ou {@code null}. */
    public ServiceTaskSpec.VolumeSnapshots config(CloudService svc) {
        if (!svc.getSpec().staticService || svc.getSpec().task == null) {
            return null;
        }
        ServiceTask task = client.resources(ServiceTask.class).inNamespace(svc.getMetadata().getNamespace())
                .withName(svc.getSpec().task).get();
        return task == null || task.getSpec().backup == null ? null : task.getSpec().backup.volumeSnapshots;
    }

    /** Prend un snapshot ; renvoie son nom. */
    public String take(CloudService svc, boolean manual) throws BackupException {
        if (!svc.getSpec().staticService) {
            throw new BackupException(409, "NotStatic", "volume snapshots need a static service");
        }
        ServiceTaskSpec.VolumeSnapshots config = config(svc);
        String ns = svc.getMetadata().getNamespace();
        String service = svc.getMetadata().getName();
        String name = (service.length() > 230 ? service.substring(0, 230) : service) + "-" + STAMP.format(clock.instant()) + (manual ? "-m" : "");
        Map<String, Object> spec = new LinkedHashMap<>();
        spec.put("source", Map.of("persistentVolumeClaimName", PodFactory.pvcName(svc)));
        if (config != null && config.className != null && !config.className.isBlank()) {
            spec.put("volumeSnapshotClassName", config.className);
        }
        GenericKubernetesResource snapshot = new GenericKubernetesResourceBuilder()
                .withApiVersion("snapshot.storage.k8s.io/v1").withKind("VolumeSnapshot")
                .withNewMetadata().withName(name).withNamespace(ns)
                    .addToLabels(Ksmc.LABEL_SERVICE, service)
                    .addToLabels(Ksmc.LABEL_MANAGED_BY, Ksmc.MANAGED_BY)
                    .addToLabels(Ksmc.LABEL_SNAPSHOT_TYPE, manual ? "manual" : "scheduled")
                .endMetadata()
                .withAdditionalProperties(Map.of("spec", spec)).build();
        if (svc.getSpec().task != null) {
            snapshot.getMetadata().getLabels().put(Ksmc.LABEL_TASK, svc.getSpec().task);
        }
        boolean running = svc.getStatus() != null && svc.getStatus().phase == CloudServiceStatus.Phase.Running;
        boolean frozen = false;
        try {
            if (running) {
                frozen = freeze(service);
            }
            client.genericKubernetesResources(CONTEXT).inNamespace(ns).resource(snapshot).create();
            waitForCut(ns, name);
        } finally {
            if (frozen) {
                try {
                    commands.send(service, BackupRequest.THAW);
                } catch (RuntimeException e) {
                    LOG.warn("Snapshot {} : reprise des écritures non confirmée ({}), le wrapper reprendra seul", name, e.getMessage());
                }
            }
        }
        events.normal(svc, "VolumeSnapshotTaken", name + (running && !frozen ? " (writes not suspended)" : ""));
        return name;
    }

    /** Suspend les écritures ; {@code false} si le service ne répond pas (snapshot pris quand même, cohérent comme après une coupure). */
    private boolean freeze(String service) throws BackupException {
        String reply;
        try {
            reply = commands.send(service, BackupRequest.FREEZE + FREEZE_SECONDS);
        } catch (RuntimeException e) {
            LOG.warn("Snapshot de {} sans suspension des écritures : {}", service, e.getMessage());
            return false;
        }
        if (reply != null && reply.startsWith("error")) {
            throw new BackupException(409, "CommandRejected", reply);
        }
        Instant deadline = clock.instant().plus(freezeTimeout);
        while (true) {
            String ready;
            try {
                ready = commands.send(service, BackupRequest.FREEZE_READY);
            } catch (RuntimeException e) {
                ready = "error: " + e.getMessage();
            }
            if (ready != null && !ready.startsWith("error")) {
                return true;
            }
            if (clock.instant().isAfter(deadline)) {
                commands.send(service, BackupRequest.THAW);
                throw new BackupException(504, "FreezeTimeout", "service " + service + " did not finish writing: " + ready);
            }
            sleep(poll);
        }
    }

    /** Attend que le stockage ait pris le snapshot ({@code status.creationTime}) ; les données peuvent être copiées ensuite. */
    private void waitForCut(String ns, String name) throws BackupException {
        Instant deadline = clock.instant().plus(cutTimeout);
        while (true) {
            Info info = info(client.genericKubernetesResources(CONTEXT).inNamespace(ns).withName(name).get());
            if (info != null && info.error() != null) {
                throw new BackupException(502, "SnapshotFailed", info.error());
            }
            if (info != null && info.created() != null) {
                return;
            }
            if (clock.instant().isAfter(deadline)) {
                throw new BackupException(504, "SnapshotTimeout", "volume snapshot " + name + " not taken after "
                        + cutTimeout.toSeconds() + " s (does the storage class support snapshots?)");
            }
            sleep(poll);
        }
    }

    public List<Info> list(String ns, String service) {
        List<Info> out = new ArrayList<>();
        for (GenericKubernetesResource r : client.genericKubernetesResources(CONTEXT).inNamespace(ns)
                .withLabel(Ksmc.LABEL_SERVICE, service).list().getItems()) {
            out.add(info(r));
        }
        out.sort(Comparator.comparing(Info::name).reversed());
        return out;
    }

    public Info get(String ns, String name) {
        return info(client.genericKubernetesResources(CONTEXT).inNamespace(ns).withName(name).get());
    }

    /** Garde les {@code keep} derniers snapshots planifiés du service. */
    public void expire(CloudService svc, int keep) {
        String ns = svc.getMetadata().getNamespace();
        List<Info> scheduled = list(ns, svc.getMetadata().getName()).stream().filter(i -> !i.manual()).toList();
        for (Info old : scheduled.subList(Math.min(keep, scheduled.size()), scheduled.size())) {
            client.genericKubernetesResources(CONTEXT).inNamespace(ns).withName(old.name()).delete();
            events.normal(svc, "VolumeSnapshotExpired", old.name());
        }
    }

    public void delete(String ns, String service, String name) throws BackupException {
        Info info = get(ns, name);
        if (info == null || list(ns, service).stream().noneMatch(i -> i.name().equals(name))) {
            throw new BackupException(404, "NotFound", "volume snapshot " + name + " not found for " + service);
        }
        client.genericKubernetesResources(CONTEXT).inNamespace(ns).withName(name).delete();
    }

    /** Demande la restauration : le controller arrête le service, recrée son volume depuis le snapshot, puis le redémarre. */
    public void restore(CloudService svc, String name) throws BackupException {
        String ns = svc.getMetadata().getNamespace();
        if (!svc.getSpec().staticService) {
            throw new BackupException(409, "NotStatic", "volume snapshots need a static service");
        }
        Info info = list(ns, svc.getMetadata().getName()).stream().filter(i -> i.name().equals(name)).findFirst()
                .orElseThrow(() -> new BackupException(404, "NotFound", "volume snapshot " + name + " not found"));
        if (!info.ready()) {
            throw new BackupException(409, "NotReady", "volume snapshot " + name + " is not ready to use yet");
        }
        String value = name + "@" + clock.millis();
        client.resources(CloudService.class).inNamespace(ns).withName(svc.getMetadata().getName())
                .edit(s -> {
                    if (s.getMetadata().getAnnotations() == null) {
                        s.getMetadata().setAnnotations(new LinkedHashMap<>());
                    }
                    s.getMetadata().getAnnotations().put(Ksmc.ANNOTATION_RESTORE_SNAPSHOT, value);
                    return s;
                });
        events.normal(svc, "SnapshotRestoreRequested", name);
    }

    @SuppressWarnings("unchecked")
    public static Info info(GenericKubernetesResource r) {
        if (r == null) {
            return null;
        }
        Map<String, Object> status = (Map<String, Object>) r.getAdditionalProperties().get("status");
        Instant created = null;
        boolean ready = false;
        String size = null;
        String error = null;
        if (status != null) {
            Object c = status.get("creationTime");
            created = c == null ? null : Instant.parse(c.toString());
            ready = Boolean.TRUE.equals(status.get("readyToUse"));
            size = status.get("restoreSize") == null ? null : status.get("restoreSize").toString();
            if (status.get("error") instanceof Map<?, ?> e && e.get("message") != null) {
                error = e.get("message").toString();
            }
        }
        Map<String, String> labels = r.getMetadata().getLabels();
        boolean manual = labels != null && "manual".equals(labels.get(Ksmc.LABEL_SNAPSHOT_TYPE));
        return new Info(r.getMetadata().getName(), created, ready, size, manual, error);
    }

    private static void sleep(Duration d) throws BackupException {
        try {
            Thread.sleep(d);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BackupException(503, "Interrupted", "interrupted");
        }
    }
}
