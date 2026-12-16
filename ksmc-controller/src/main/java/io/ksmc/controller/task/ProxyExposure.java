package io.ksmc.controller.task;

import io.fabric8.kubernetes.api.model.LoadBalancerIngress;
import io.fabric8.kubernetes.api.model.Service;
import io.fabric8.kubernetes.api.model.ServiceBuilder;
import io.fabric8.kubernetes.api.model.ServicePort;
import io.fabric8.kubernetes.api.model.ServicePortBuilder;
import io.ksmc.api.model.Environment;
import io.ksmc.api.model.Ksmc;
import io.ksmc.api.model.ServiceTask;
import io.ksmc.api.model.ServiceTaskSpec;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Service Kubernetes exposant une task proxy hors du cluster. Il porte le nom de la task et ne répartit
 * les connexions que sur les proxies prêts (sonde de readiness).
 */
public final class ProxyExposure {
    /** Port de Geyser dans le Pod : TCP pour l'annonce, UDP pour le jeu. */
    public static final int BEDROCK_PORT = 19132;

    private ProxyExposure() {
    }

    public static boolean applies(ServiceTask task) {
        return task.getSpec().environment == Environment.PROXY;
    }

    public static Service build(ServiceTask task) {
        ServiceTaskSpec.Expose expose = task.getSpec().expose == null ? new ServiceTaskSpec.Expose() : task.getSpec().expose;
        String name = task.getMetadata().getName();
        Map<String, String> labels = new LinkedHashMap<>(expose.labels);
        labels.put(Ksmc.LABEL_TASK, name);
        labels.put(Ksmc.LABEL_MANAGED_BY, Ksmc.MANAGED_BY);
        ServicePortBuilder port = new ServicePortBuilder().withName("minecraft").withProtocol("TCP")
                .withPort(expose.port).withNewTargetPort("minecraft");
        if (expose.type == ServiceTaskSpec.Expose.Type.NodePort && expose.nodePort != null) {
            port.withNodePort(expose.nodePort);
        }
        ServiceBuilder svc = new ServiceBuilder()
                .withNewMetadata().withName(name).withNamespace(task.getMetadata().getNamespace())
                    .withLabels(labels).withAnnotations(new LinkedHashMap<>(expose.annotations)).endMetadata()
                .withNewSpec()
                    .withType(expose.type.name())
                    .withSelector(Map.of(Ksmc.LABEL_TASK, name, Ksmc.LABEL_ENVIRONMENT, "proxy"))
                    .withPorts(ports(expose, port.build()))
                .endSpec();
        if (expose.type != ServiceTaskSpec.Expose.Type.ClusterIP) {
            if (expose.externalTrafficPolicy != null) {
                svc.editSpec().withExternalTrafficPolicy(expose.externalTrafficPolicy).endSpec();
            }
        }
        if (expose.type == ServiceTaskSpec.Expose.Type.LoadBalancer && !expose.loadBalancerSourceRanges.isEmpty()) {
            svc.editSpec().withLoadBalancerSourceRanges(expose.loadBalancerSourceRanges).endSpec();
        }
        return svc.build();
    }

    private static List<ServicePort> ports(ServiceTaskSpec.Expose expose, ServicePort minecraft) {
        List<ServicePort> ports = new ArrayList<>(List.of(minecraft));
        if (expose.bedrock != null) {
            for (String protocol : List.of("TCP", "UDP")) {
                ServicePortBuilder p = new ServicePortBuilder().withName("bedrock-" + protocol.toLowerCase(Locale.ROOT))
                        .withProtocol(protocol).withPort(expose.bedrock.port).withNewTargetPort(BEDROCK_PORT);
                if (expose.type == ServiceTaskSpec.Expose.Type.NodePort && expose.bedrock.nodePort != null) {
                    p.withNodePort(expose.bedrock.nodePort);
                }
                ports.add(p.build());
            }
        }
        return ports;
    }

    /**
     * Options JVM de Geyser (prioritaires sur son fichier de configuration). Le proxy n'a pas lui-même d'adresse publique : il faut
     * donner aux joueurs celle du Service.
     *
     * @param exposed Service de la task, ou {@code null} s'il n'existe pas encore
     */
    public static List<String> bedrockOptions(ServiceTaskSpec.Expose expose, Service exposed) {
        boolean node = expose.type == ServiceTaskSpec.Expose.Type.NodePort && expose.bedrock.nodePort != null;
        int port = node ? expose.bedrock.nodePort : expose.bedrock.port;
        List<String> addresses = new ArrayList<>(expose.bedrock.advertiseAddresses);
        if (addresses.isEmpty() && exposed != null && exposed.getStatus() != null && exposed.getStatus().getLoadBalancer() != null) {
            for (LoadBalancerIngress i : exposed.getStatus().getLoadBalancer().getIngress()) {
                addresses.add(i.getIp() != null ? i.getIp() : i.getHostname());
            }
        }
        List<String> options = new ArrayList<>(List.of("-DgeyserTransport=nethernet", "-DgeyserUdpPort=" + BEDROCK_PORT));
        if (!addresses.isEmpty()) {
            options.add("-DgeyserAdvertiseAddresses=" + addresses.stream().map(a -> withPort(a.trim(), port)).collect(Collectors.joining(",")));
        }
        return options;
    }

    private static String withPort(String address, int port) {
        if (address.startsWith("[")) {
            return address.endsWith("]") ? address + ":" + port : address;
        }
        long colons = address.chars().filter(c -> c == ':').count();
        return colons == 0 ? address + ":" + port : colons == 1 ? address : "[" + address + "]:" + port;
    }
}
