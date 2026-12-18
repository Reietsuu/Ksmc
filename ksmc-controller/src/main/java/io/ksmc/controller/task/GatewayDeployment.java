package io.ksmc.controller.task;

import io.fabric8.kubernetes.api.model.ContainerBuilder;
import io.fabric8.kubernetes.api.model.EnvVar;
import io.fabric8.kubernetes.api.model.IntOrString;
import io.fabric8.kubernetes.api.model.Quantity;
import io.fabric8.kubernetes.api.model.ResourceRequirements;
import io.fabric8.kubernetes.api.model.ResourceRequirementsBuilder;
import io.fabric8.kubernetes.api.model.apps.Deployment;
import io.fabric8.kubernetes.api.model.apps.DeploymentBuilder;
import io.ksmc.api.model.Ksmc;
import io.ksmc.api.model.ServiceTask;
import io.ksmc.api.model.ServiceTaskSpec;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Deployment du répartiteur d'une task proxy ({@code expose.gateway}) : image du controller, commande {@code gateway}. */
public final class GatewayDeployment {
    public static final String LABEL_GATEWAY = Ksmc.GROUP + "/gateway";
    public static final String SERVICE_ACCOUNT = "ksmc-gateway";
    static final int HEALTH_PORT = 8090;

    private GatewayDeployment() {
    }

    public static boolean enabled(ServiceTask task) {
        return task.getSpec().expose != null && task.getSpec().expose.gateway != null;
    }

    public static String name(String task) {
        return task + "-gateway";
    }

    /** Image du controller (variable posée par le chart). */
    public static String image(Map<String, String> env) {
        return env.getOrDefault("KSMC_CONTROLLER_IMAGE", "ghcr.io/reietsuu/ksmc-controller:latest");
    }

    public static Deployment build(ServiceTask task, String image) {
        ServiceTaskSpec.Expose expose = task.getSpec().expose;
        ServiceTaskSpec.Gateway gw = expose.gateway;
        String taskName = task.getMetadata().getName();
        Map<String, String> selector = Map.of(LABEL_GATEWAY, taskName);
        Map<String, String> labels = new LinkedHashMap<>(selector);
        labels.put(Ksmc.LABEL_TASK, taskName);
        labels.put(Ksmc.LABEL_MANAGED_BY, Ksmc.MANAGED_BY);
        ResourceRequirements resources = gw.resources != null ? gw.resources : new ResourceRequirementsBuilder()
                .addToRequests("cpu", new Quantity("100m")).addToRequests("memory", new Quantity("192Mi"))
                .addToLimits("memory", new Quantity("384Mi")).build();
        List<EnvVar> env = new java.util.ArrayList<>(List.of(
                new EnvVar("KSMC_NAMESPACE", task.getMetadata().getNamespace(), null),
                new EnvVar("KSMC_GATEWAY_TASK", taskName, null),
                new EnvVar("KSMC_GATEWAY_ACCEPT_PROXY_PROTOCOL", String.valueOf(expose.proxyProtocol), null),
                new EnvVar("JAVA_OPTS", "-XX:MaxRAMPercentage=60 -XX:+ExitOnOutOfMemoryError", null)));
        if (gw.shield != null) {
            // plages et fournisseur relus comme le fera le répartiteur : une erreur reste sur la task, le répartiteur en place continue
            new GatewayShield(gw.shield.provider == null ? null : gw.shield.provider.name().toLowerCase(java.util.Locale.ROOT),
                    gw.shield.cidrs);
            env.add(new EnvVar("KSMC_GATEWAY_SHIELD_PROVIDER",
                    gw.shield.provider == null ? "" : gw.shield.provider.name().toLowerCase(java.util.Locale.ROOT), null));
            env.add(new EnvVar("KSMC_GATEWAY_SHIELD_CIDRS", String.join(",", gw.shield.cidrs), null));
        }
        Deployment deployment = new DeploymentBuilder()
                .withNewMetadata().withName(name(taskName)).withNamespace(task.getMetadata().getNamespace()).withLabels(labels).endMetadata()
                .withNewSpec()
                    .withReplicas(gw.replicas)
                    .withNewSelector().withMatchLabels(selector).endSelector()
                    .withNewTemplate()
                        .withNewMetadata().withLabels(labels).endMetadata()
                        .withNewSpec()
                            .withServiceAccountName(SERVICE_ACCOUNT)
                            .withNewSecurityContext().withRunAsNonRoot(true).endSecurityContext()
                            .withContainers(new ContainerBuilder().withName("gateway").withImage(image).withArgs("gateway")
                                    .withEnv(env).withResources(resources)
                                    .addNewPort().withName("minecraft").withContainerPort(Gateway.PORT).withHostPort(gw.hostPort).endPort()
                                    .addNewPort().withName("health").withContainerPort(HEALTH_PORT).endPort()
                                    .withNewReadinessProbe().withNewHttpGet().withPath("/ready").withPort(new IntOrString("health"))
                                        .endHttpGet().withPeriodSeconds(3).endReadinessProbe()
                                    .withNewLivenessProbe().withNewHttpGet().withPath("/healthz").withPort(new IntOrString("health"))
                                        .endHttpGet().withPeriodSeconds(10).withFailureThreshold(3).endLivenessProbe()
                                    .build())
                        .endSpec()
                    .endTemplate()
                .endSpec().build();
        if (gw.hostPort != null) {
            // un port de nœud ne s'ouvre qu'une fois par nœud : un répartiteur par nœud, remplacés un à un
            deployment.getSpec().setStrategy(new io.fabric8.kubernetes.api.model.apps.DeploymentStrategyBuilder()
                    .withType("RollingUpdate").withNewRollingUpdate().withMaxSurge(new IntOrString(0))
                    .withMaxUnavailable(new IntOrString(1)).endRollingUpdate().build());
            deployment.getSpec().getTemplate().getSpec().setAffinity(new io.fabric8.kubernetes.api.model.AffinityBuilder()
                    .withNewPodAntiAffinity().addNewRequiredDuringSchedulingIgnoredDuringExecution()
                        .withTopologyKey("kubernetes.io/hostname").withNewLabelSelector().withMatchLabels(selector).endLabelSelector()
                    .endRequiredDuringSchedulingIgnoredDuringExecution().endPodAntiAffinity().build());
        }
        return deployment;
    }
}
