package io.ksmc.controller.reconciler;

import io.javaoperatorsdk.operator.api.reconciler.Context;
import io.javaoperatorsdk.operator.api.reconciler.ErrorStatusUpdateControl;
import io.javaoperatorsdk.operator.api.reconciler.Reconciler;
import io.javaoperatorsdk.operator.api.reconciler.UpdateControl;
import io.ksmc.api.model.KsmcStatus;
import io.ksmc.api.model.ServiceGroup;

/**
 * Statut des {@link ServiceGroup}. La propagation des changements vers les tasks est assurée par
 * {@link ServiceTaskReconciler}, qui surveille les groupes de son namespace.
 */
public final class ServiceGroupReconciler implements Reconciler<ServiceGroup> {
    static final java.time.Duration OWNERSHIP_RECHECK = java.time.Duration.ofSeconds(5);
    private io.ksmc.controller.shard.Ownership ownership = io.ksmc.controller.shard.Ownership.ALL;

    /** Controllers actifs en parallèle : ne traiter que les ressources de ce réplica. */
    public ServiceGroupReconciler withOwnership(io.ksmc.controller.shard.Ownership ownership) {
        this.ownership = ownership;
        return this;
    }


    @Override
    public ErrorStatusUpdateControl<ServiceGroup> updateErrorStatus(ServiceGroup group, Context<ServiceGroup> context, Exception e) {
        return DeletedPrimary.handle(context.getClient(), group, e);
    }

    @Override
    public UpdateControl<ServiceGroup> reconcile(ServiceGroup group, Context<ServiceGroup> context) {
        if (!ownership.owns(io.ksmc.controller.shard.Ownership.key("ServiceGroup", group.getMetadata().getName()))) {
            // traité par un autre controller actif ; revérifié si la répartition change
            return UpdateControl.<ServiceGroup>noUpdate().rescheduleAfter(OWNERSHIP_RECHECK);
        }
        KsmcStatus status = group.getStatus() == null ? new KsmcStatus() : group.getStatus();
        long generation = group.getMetadata().getGeneration() == null ? 0 : group.getMetadata().getGeneration();
        if (status.observedGeneration != null && status.observedGeneration == generation) {
            return UpdateControl.noUpdate();
        }
        status.observedGeneration = generation;
        Conditions.set(status, generation, Conditions.READY, true, "Accepted", null);
        group.setStatus(status);
        return UpdateControl.patchStatus(group);
    }
}
