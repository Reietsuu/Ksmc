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
                maxServiceCount: 1
                expose:
                  type: NodePort
                  bedrock: {nodePort: 30132, advertiseAddresses: [play.example.com, "203.0.113.5:40000", "2001:db8::1"]}
                """);
        var svc = ProxyExposure.build(t);
        assertThat(svc.getSpec().getPorts()).extracting(p -> p.getName() + " " + p.getProtocol() + " " + p.getPort() + " " + p.getNodePort())
                .containsExactly("minecraft TCP 25565 null", "bedrock-tcp TCP 19132 30132", "bedrock-udp UDP 19132 30132");
        assertThat(ProxyExposure.bedrockOptions(t.getSpec().expose, svc)).contains("-DgeyserTransport=nethernet",
                "-DgeyserAdvertiseAddresses=play.example.com:30132,203.0.113.5:40000,[2001:db8::1]:30132");

        ServiceTask lb = task("maxServiceCount: 1\nexpose: {bedrock: {port: 19200}}");
        var exposed = ProxyExposure.build(lb);
        assertThat(ProxyExposure.bedrockOptions(lb.getSpec().expose, exposed)).noneMatch(o -> o.contains("Advertise"));
        var ready = exposed.edit().withNewStatus().withNewLoadBalancer().addNewIngress().withIp("198.51.100.7").endIngress()
                .endLoadBalancer().endStatus().build();
        assertThat(ProxyExposure.bedrockOptions(lb.getSpec().expose, ready)).contains("-DgeyserAdvertiseAddresses=198.51.100.7:19200");
    }

    @Test
    void severalBedrockProxiesGetTheirOwnUdpAddress() {
        ServiceTask t = task("""
                maxServiceCount: 3
                expose:
                  type: NodePort
                  externalTrafficPolicy: Local
                  bedrock: {nodePort: 30132, advertiseAddresses: [play.example.com, "203.0.113.5:40000", "[2001:db8::1]:1"]}
                """);
        assertThat(ProxyExposure.bedrockPerProxy(t.getSpec())).isTrue();
        assertThat(ProxyExposure.build(t).getSpec().getPorts()).extracting(p -> p.getName() + " " + p.getProtocol())
                .containsExactly("minecraft TCP", "bedrock-tcp TCP");
        var media = ProxyExposure.media(t, "proxy-2");
        assertThat(media.getMetadata().getName()).isEqualTo("proxy-2-bedrock");
        assertThat(media.getSpec().getSelector()).containsExactly(java.util.Map.entry("ksmc.io/service", "proxy-2"));
        assertThat(media.getSpec().getPorts()).extracting(p -> p.getProtocol() + " " + p.getPort() + " " + p.getNodePort())
                .containsExactly("UDP 19132 null");
        assertThat(media.getSpec().getExternalTrafficPolicy()).isEqualTo("Local");
        assertThat(ProxyExposure.bedrockOptions(t.getSpec().expose, media, true)).as("port pas encore attribué").isNull();
        media.getSpec().getPorts().get(0).setNodePort(31007);
        assertThat(ProxyExposure.bedrockOptions(t.getSpec().expose, media, true))
                .contains("-DgeyserAdvertiseAddresses=play.example.com:31007,203.0.113.5:31007,[2001:db8::1]:31007");

        ServiceTask lb = task("maxServiceCount: 2\nexpose: {bedrock: {port: 19200}}");
        var lbMedia = ProxyExposure.media(lb, "proxy-1");
        assertThat(lbMedia.getSpec().getType()).isEqualTo("LoadBalancer");
        assertThat(ProxyExposure.bedrockOptions(lb.getSpec().expose, lbMedia, true)).as("load balancer sans adresse").isNull();
        var ready = lbMedia.edit().withNewStatus().withNewLoadBalancer().addNewIngress().withIp("198.51.100.8").endIngress()
                .endLoadBalancer().endStatus().build();
        assertThat(ProxyExposure.bedrockOptions(lb.getSpec().expose, ready, true)).contains("-DgeyserAdvertiseAddresses=198.51.100.8:19200");
        assertThat(ProxyExposure.bedrockPerProxy(task("maxServiceCount: 1\nexpose: {bedrock: {}}").getSpec())).isFalse();
    }
}
