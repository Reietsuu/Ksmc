package io.ksmc.controller.cluster;

import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.informers.SharedIndexInformer;
import io.ksmc.api.model.CloudService;
import io.ksmc.controller.shard.Ownership;

/** Multi-cluster : un service appartient au controller de son cluster (les rapports des autres sont ignorés). */
public final class LocalServices implements Ownership {
    private static final String PREFIX = "CloudService/";
    private final SharedIndexInformer<CloudService> informer;
    private final String namespace;

    public LocalServices(KubernetesClient client, String namespace) {
        this.namespace = namespace;
        this.informer = client.resources(CloudService.class).inNamespace(namespace).inform();
    }

    @Override
    public boolean owns(String key) {
        return !key.startsWith(PREFIX) || informer.getStore().getByKey(namespace + "/" + key.substring(PREFIX.length())) != null;
    }
}
