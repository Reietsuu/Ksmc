package io.ksmc.controller.reconciler;

import io.fabric8.kubernetes.api.model.HasMetadata;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientException;
import io.javaoperatorsdk.operator.api.reconciler.ErrorStatusUpdateControl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Erreur 404 d'une réconciliation dont la ressource vient d'être supprimée (typiquement le patch du statut) :
 * il n'y a plus rien à faire, donc ni avertissement ni nouvel essai. Toute autre erreur suit le traitement par défaut.
 */
final class DeletedPrimary {
    private static final Logger LOG = LoggerFactory.getLogger(DeletedPrimary.class);

    private DeletedPrimary() {
    }

    static <P extends HasMetadata> ErrorStatusUpdateControl<P> handle(KubernetesClient client, P resource, Exception e) {
        if (isNotFound(e) && isGone(client, resource)) {
            LOG.debug("{} {} supprimé pendant sa réconciliation", resource.getKind(), resource.getMetadata().getName());
            return ErrorStatusUpdateControl.<P>noStatusUpdate().withNoRetry();
        }
        return ErrorStatusUpdateControl.defaultErrorProcessing();
    }

    private static boolean isNotFound(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof KubernetesClientException k && k.getCode() == 404) {
                return true;
            }
        }
        return false;
    }

    /** Supprimée, ou remplacée par une ressource du même nom (que son propre événement fera réconcilier). */
    private static boolean isGone(KubernetesClient client, HasMetadata resource) {
        try {
            HasMetadata current = client.resource(resource).get();
            return current == null || !current.getMetadata().getUid().equals(resource.getMetadata().getUid());
        } catch (KubernetesClientException e) {
            return false;
        }
    }
}
