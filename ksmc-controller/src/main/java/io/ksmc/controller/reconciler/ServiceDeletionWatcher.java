package io.ksmc.controller.reconciler;

import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.informers.ResourceEventHandler;
import io.fabric8.kubernetes.client.informers.SharedIndexInformer;
import io.ksmc.api.model.CloudService;
import io.ksmc.controller.bridge.BridgeHub;
import io.ksmc.controller.messaging.CloudEvents;
import io.ksmc.controller.messaging.Snapshots;
import java.util.Objects;

/**
 * Publie {@code service.deleted} et retire le service du registre des bridges pour toute suppression, quelle que soit
 * son origine (task, API, CLI, {@code kubectl delete}). Un informer dédié plutôt qu'un finalizer : une suppression
 * n'est jamais bloquée si le controller est absent, et un service recréé aussitôt sous le même nom (cas courant, les
 * numéros sont réutilisés) ne masque pas la suppression du précédent, contrairement à la file du reconciler.
 * Les suppressions faites pendant que le controller est arrêté ne sont pas publiées.
 */
public final class ServiceDeletionWatcher implements ResourceEventHandler<CloudService>, AutoCloseable {
    private final CloudEvents events;
    private final BridgeHub bridges;
    private SharedIndexInformer<CloudService> informer;

    public ServiceDeletionWatcher(CloudEvents events, BridgeHub bridges) {
        this.events = events;
        this.bridges = bridges;
    }

    public ServiceDeletionWatcher start(KubernetesClient client, String namespace) {
        informer = client.resources(CloudService.class).inNamespace(namespace).inform(this);
        return this;
    }

    @Override
    public void onAdd(CloudService svc) {
        // rien : la création est suivie par le reconciler
    }

    @Override
    public void onUpdate(CloudService before, CloudService after) {
        // Suppression et recréation manquées ensemble (reconnexion du watch) : vues comme une mise à jour.
        if (!Objects.equals(before.getMetadata().getUid(), after.getMetadata().getUid())) {
            deleted(before);
        }
    }

    @Override
    public void onDelete(CloudService svc, boolean finalStateUnknown) {
        deleted(svc);
    }

    private void deleted(CloudService svc) {
        bridges.remove(svc.getMetadata().getName());
        events.publish(Snapshots.service("service.deleted", svc));
    }

    @Override
    public void close() {
        if (informer != null) {
            informer.close();
        }
    }
}
