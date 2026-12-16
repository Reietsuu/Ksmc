package io.ksmc.e2e;

import static io.ksmc.e2e.BridgeNetworkingE2eTest.logs;
import static io.ksmc.e2e.BridgeNetworkingE2eTest.running;
import static io.ksmc.e2e.BridgeNetworkingE2eTest.task;
import static io.ksmc.e2e.E2eSupport.CLIENT;
import static io.ksmc.e2e.E2eSupport.NAMESPACE;
import static io.ksmc.e2e.E2eSupport.await;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.fabric8.kubernetes.client.KubernetesClientException;
import io.fabric8.kubernetes.client.LocalPortForward;
import io.ksmc.api.model.ServiceTask;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

/** Scénarios du change p31 : proxy ouvert aux joueurs Bedrock et serveur Purpur. */
class BedrockE2eTest {
    static final String PROXY = """
            apiVersion: ksmc.io/v1alpha1
            kind: ServiceTask
            metadata: {name: e2eg-proxy, labels: {e2e: bedrock}}
            spec:
              environment: proxy
              software: {name: velocity, version: latest}
              memoryMb: 768
              minServiceCount: 1
              maxServiceCount: %d
              bridge: {forwarding: legacy}
              properties: {ksmc.online-mode: "false"}
              expose:
                type: ClusterIP
                bedrock: {advertiseAddresses: [192.168.1.50]}
            """;

    @AfterAll
    static void tearDown() {
        CLIENT.resources(ServiceTask.class).inNamespace(NAMESPACE).withLabel("e2e", "bedrock").delete();
        await("services supprimés", Duration.ofMinutes(3), () -> CLIENT.pods().inNamespace(NAMESPACE).list().getItems()
                .stream().noneMatch(p -> p.getMetadata().getName().startsWith("e2eg-")));
    }

    @Test
    void geyserAnswersOnTheProxyService() throws Exception {
        assertThatThrownBy(() -> task(PROXY.formatted(2))).isInstanceOf(KubernetesClientException.class)
                .hasMessageContaining("maxServiceCount: 1");
        task(PROXY.formatted(1));
        await("proxy Bedrock Running", Duration.ofMinutes(8), () -> running("e2eg-proxy-1"));
        assertThat(CLIENT.services().inNamespace(NAMESPACE).withName("e2eg-proxy").get().getSpec().getPorts())
                .extracting(p -> p.getProtocol() + " " + p.getPort()).containsExactly("TCP 25565", "TCP 19132", "UDP 19132");
        await("Geyser démarré", Duration.ofMinutes(2), () -> logs("e2eg-proxy-1").contains("Built-in signaling started"));
        assertThat(logs("e2eg-proxy-1")).contains("Loaded plugin floodgate").contains("geyserAdvertiseAddresses=192.168.1.50:19132");
        try (LocalPortForward forward = CLIENT.pods().inNamespace(NAMESPACE).withName("e2eg-proxy-1").portForward(19132)) {
            // Chemin inconnu : une réponse HTTP suffit à montrer que l'annonce écoute.
            HttpResponse<String> r = HttpClient.newHttpClient().send(HttpRequest.newBuilder(
                    URI.create("http://127.0.0.1:" + forward.getLocalPort() + "/")).timeout(Duration.ofSeconds(10)).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(r.statusCode()).isEqualTo(404);
        }
    }

    @Test
    void purpurReachesRunning() {
        task("""
                apiVersion: ksmc.io/v1alpha1
                kind: ServiceTask
                metadata: {name: e2eg-purpur, labels: {e2e: bedrock}}
                spec:
                  environment: server
                  software: {name: purpur, version: latest}
                  memoryMb: 1024
                  minServiceCount: 1
                """);
        await("Purpur Running", Duration.ofMinutes(10), () -> running("e2eg-purpur-1"));
        assertThat(logs("e2eg-purpur-1")).contains("Purpur");
    }
}
