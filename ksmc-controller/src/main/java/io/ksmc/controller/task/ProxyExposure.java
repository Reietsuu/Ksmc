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

    /** Plusieurs proxies Bedrock : chacun reçoit le jeu (UDP) sur sa propre adresse, l'annonce (TCP) restant commune. */
    public static boolean bedrockPerProxy(ServiceTaskSpec spec) {
        return spec.expose != null && spec.expose.bedrock != null && spec.maxServiceCount != 1;
    }

    /** Service UDP propre au proxy {@code service} : NetherNet y envoie le jeu, Kubernetes ne pouvant pas garder les deux connexions ensemble. */
    public static String mediaServiceName(String service) {
        return service + "-bedrock";
    }

    public static Service media(ServiceTask task, String service) {
        ServiceTaskSpec.Expose expose = task.getSpec().expose;
        Map<String, String> labels = new LinkedHashMap<>(expose.labels);
        labels.put(Ksmc.LABEL_TASK, task.getMetadata().getName());
        labels.put(Ksmc.LABEL_SERVICE, service);
        labels.put(Ksmc.LABEL_MANAGED_BY, Ksmc.MANAGED_BY);
        ServiceBuilder svc = new ServiceBuilder()
                .withNewMetadata().withName(mediaServiceName(service)).withNamespace(task.getMetadata().getNamespace())
                    .withLabels(labels).withAnnotations(new LinkedHashMap<>(expose.annotations)).endMetadata()
                .withNewSpec()
                    .withType(expose.type.name())
                    .withSelector(Map.of(Ksmc.LABEL_SERVICE, service))
                    // port attribué par Kubernetes en NodePort : il doit différer d'un proxy à l'autre
                    .withPorts(new ServicePortBuilder().withName("bedrock-udp").withProtocol("UDP").withPort(expose.bedrock.port)
                            .withNewTargetPort(BEDROCK_PORT).build())
                    .withExternalTrafficPolicy(expose.externalTrafficPolicy)
                .endSpec();
        if (expose.type == ServiceTaskSpec.Expose.Type.LoadBalancer && !expose.loadBalancerSourceRanges.isEmpty()) {
            svc.editSpec().withLoadBalancerSourceRanges(expose.loadBalancerSourceRanges).endSpec();
        }
        return svc.build();
    }

    public static Service build(ServiceTask task) {
        ServiceTaskSpec.Expose expose = task.getSpec().expose == null ? new ServiceTaskSpec.Expose() : task.getSpec().expose;
        String name = task.getMetadata().getName();
        ServiceTaskSpec.Expose.Type type = effectiveType(expose);
        Map<String, String> labels = new LinkedHashMap<>(expose.labels);
        labels.put(Ksmc.LABEL_TASK, name);
        labels.put(Ksmc.LABEL_MANAGED_BY, Ksmc.MANAGED_BY);
        ServicePortBuilder port = new ServicePortBuilder().withName("minecraft").withProtocol("TCP")
                .withPort(expose.port).withNewTargetPort("minecraft");
        if (type == ServiceTaskSpec.Expose.Type.NodePort && expose.nodePort != null) {
            port.withNodePort(expose.nodePort);
        }
        ServiceBuilder svc = new ServiceBuilder()
                .withNewMetadata().withName(name).withNamespace(task.getMetadata().getNamespace())
                    .withLabels(labels).withAnnotations(new LinkedHashMap<>(expose.annotations)).endMetadata()
                .withNewSpec()
                    .withType(type.name())
                    // avec le répartiteur, le Service mène à lui ; il choisit ensuite le proxy
                    .withSelector(expose.gateway != null ? Map.of(GatewayDeployment.LABEL_GATEWAY, name)
                            : Map.of(Ksmc.LABEL_TASK, name, Ksmc.LABEL_ENVIRONMENT, "proxy"))
                    .withPorts(ports(expose, port.build(), bedrockPerProxy(task.getSpec())))
                .endSpec();
        if (type != ServiceTaskSpec.Expose.Type.ClusterIP) {
            if (expose.externalTrafficPolicy != null) {
                svc.editSpec().withExternalTrafficPolicy(expose.externalTrafficPolicy).endSpec();
            }
        }
        if (type == ServiceTaskSpec.Expose.Type.LoadBalancer && !expose.loadBalancerSourceRanges.isEmpty()) {
            svc.editSpec().withLoadBalancerSourceRanges(expose.loadBalancerSourceRanges).endSpec();
        }
        return svc.build();
    }

    /** Répartiteur sur le port des nœuds : le Service ne sert plus qu'à l'intérieur du cluster (pas de second load balancer). */
    static ServiceTaskSpec.Expose.Type effectiveType(ServiceTaskSpec.Expose expose) {
        return expose.gateway != null && expose.gateway.hostPort != null ? ServiceTaskSpec.Expose.Type.ClusterIP : expose.type;
    }

    private static List<ServicePort> ports(ServiceTaskSpec.Expose expose, ServicePort minecraft, boolean perProxy) {
        List<ServicePort> ports = new ArrayList<>(List.of(minecraft));
        if (expose.bedrock != null) {
            for (String protocol : perProxy ? List.of("TCP") : List.of("TCP", "UDP")) {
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
        return options(expose.bedrock.advertiseAddresses, node ? expose.bedrock.nodePort : expose.bedrock.port, exposed);
    }

    /**
     * Options de Geyser pour un proxy parmi plusieurs : il annonce l'adresse de son Service UDP.
     *
     * @return {@code null} tant que Kubernetes n'a pas donné d'adresse au Service
     */
    public static List<String> bedrockOptions(ServiceTaskSpec.Expose expose, Service media, boolean perProxy) {
        if (media == null || media.getSpec() == null || media.getSpec().getPorts().isEmpty()) {
            return null;
        }
        if (expose.type == ServiceTaskSpec.Expose.Type.NodePort) {
            Integer nodePort = media.getSpec().getPorts().get(0).getNodePort();
            if (nodePort == null) {
                return null;
            }
            List<String> hosts = new ArrayList<>();
            for (String a : expose.bedrock.advertiseAddresses) {
                hosts.add(host(a.trim()));
            }
            return options(hosts, nodePort, null);
        }
        List<String> options = options(List.of(), expose.bedrock.port, media);
        return options.stream().anyMatch(o -> o.startsWith("-DgeyserAdvertiseAddresses=")) ? options : null;
    }

    /** Adresse sans son port. */
    static String host(String address) {
        if (address.startsWith("[")) {
            int end = address.indexOf(']');
            return end < 0 ? address : address.substring(0, end + 1);
        }
        long colons = address.chars().filter(c -> c == ':').count();
        return colons == 1 ? address.substring(0, address.indexOf(':')) : address;
    }

    private static List<String> options(List<String> advertised, int port, Service exposed) {
        List<String> addresses = new ArrayList<>(advertised);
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
