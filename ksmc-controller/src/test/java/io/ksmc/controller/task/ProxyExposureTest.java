package io.ksmc.controller.task;

import static org.assertj.core.api.Assertions.assertThat;

import io.fabric8.kubernetes.client.utils.Serialization;
import io.ksmc.api.model.ServiceTask;
import org.junit.jupiter.api.Test;

class ProxyExposureTest {

    static ServiceTask task(String expose) {
        return Serialization.unmarshal("""
                apiVersion: ksmc.io/v1alpha1
                kind: ServiceTask
                metadata: {name: proxy, namespace: prod}
                spec:
                  environment: proxy
                  software: {name: velocity}
                %s
                """.formatted(expose.indent(2)), ServiceTask.class);
    }

    @Test
    void defaultsToLoadBalancerOnMinecraftPort() {
        var svc = ProxyExposure.build(task(""));
        assertThat(svc.getSpec().getType()).isEqualTo("LoadBalancer");
        assertThat(svc.getSpec().getPorts().get(0).getPort()).isEqualTo(25565);
        assertThat(svc.getSpec().getPorts().get(0).getTargetPort().getStrVal()).isEqualTo("minecraft");
        assertThat(svc.getSpec().getSelector()).containsEntry("ksmc.io/task", "proxy").containsEntry("ksmc.io/environment", "proxy");
    }

    @Test
    void nodePortWithAnnotationsAndPolicies() {
        var svc = ProxyExposure.build(task("""
                expose:
                  type: NodePort
                  nodePort: 30565
                  annotations: {lb.example.com/ip: 1.2.3.4}
                  labels: {team: games}
                  externalTrafficPolicy: Local
                """));
        assertThat(svc.getSpec().getType()).isEqualTo("NodePort");
        assertThat(svc.getSpec().getPorts().get(0).getNodePort()).isEqualTo(30565);
        assertThat(svc.getSpec().getExternalTrafficPolicy()).isEqualTo("Local");
        assertThat(svc.getMetadata().getAnnotations()).containsEntry("lb.example.com/ip", "1.2.3.4");
        assertThat(svc.getMetadata().getLabels()).containsEntry("team", "games").containsEntry("ksmc.io/task", "proxy");
    }

    @Test
    void loadBalancerSourceRanges() {
        var svc = ProxyExposure.build(task("expose: {loadBalancerSourceRanges: [10.0.0.0/8]}"));
        assertThat(svc.getSpec().getLoadBalancerSourceRanges()).containsExactly("10.0.0.0/8");
    }

    @Test
    void bedrockOpensTcpAndUdpAndAdvertisesThePublicAddress() {
        ServiceTask t = task("""
                expose:
                  type: NodePort
                  bedrock: {nodePort: 30132, advertiseAddresses: [play.example.com, "203.0.113.5:40000", "2001:db8::1"]}
                """);
        var svc = ProxyExposure.build(t);
        assertThat(svc.getSpec().getPorts()).extracting(p -> p.getName() + " " + p.getProtocol() + " " + p.getPort() + " " + p.getNodePort())
                .containsExactly("minecraft TCP 25565 null", "bedrock-tcp TCP 19132 30132", "bedrock-udp UDP 19132 30132");
        assertThat(ProxyExposure.bedrockOptions(t.getSpec().expose, svc)).contains("-DgeyserTransport=nethernet",
                "-DgeyserAdvertiseAddresses=play.example.com:30132,203.0.113.5:40000,[2001:db8::1]:30132");

        ServiceTask lb = task("expose: {bedrock: {port: 19200}}");
        var exposed = ProxyExposure.build(lb);
        assertThat(ProxyExposure.bedrockOptions(lb.getSpec().expose, exposed)).noneMatch(o -> o.contains("Advertise"));
        var ready = exposed.edit().withNewStatus().withNewLoadBalancer().addNewIngress().withIp("198.51.100.7").endIngress()
                .endLoadBalancer().endStatus().build();
        assertThat(ProxyExposure.bedrockOptions(lb.getSpec().expose, ready)).contains("-DgeyserAdvertiseAddresses=198.51.100.7:19200");
    }
}
