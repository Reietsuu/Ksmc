package io.ksmc.e2e;

import static io.ksmc.e2e.E2eSupport.CLIENT;
import static io.ksmc.e2e.E2eSupport.NAMESPACE;
import static io.ksmc.e2e.E2eSupport.await;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import io.fabric8.kubernetes.client.utils.Serialization;
import io.ksmc.api.model.ServiceTask;
import java.net.http.HttpResponse;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/** Sauvegarder le réseau, perdre un template et une task, puis tout retrouver après le redémarrage du controller. */
class NetworkBackupE2eTest {
    static final String BACKUPS = "/api/v1/backups";
    static final String FILE = "/api/v1/templates/e2e-network/default/files/marker.txt";
    static final String TASK = "e2e-network";

    private static JsonNode backups(ApiClient api) {
        return ApiClient.json(api.call("GET", BACKUPS, api.admin(), null));
    }

    private static ServiceTask task() {
        return CLIENT.resources(ServiceTask.class).inNamespace(NAMESPACE).withName(TASK).get();
    }

    @Test
    void lostTemplatesAndTasksComeBack() throws Exception {
        String id;
        try (ApiClient api = new ApiClient()) {
            assertThat(api.call("PUT", FILE, api.admin(), "avant").statusCode()).isLessThan(300);
            CLIENT.resource(Serialization.unmarshal("""
                    apiVersion: ksmc.io/v1alpha1
                    kind: ServiceTask
                    metadata: {name: %s}
                    spec:
                      environment: server
                      software: {name: paper, version: latest}
                      memoryMb: 777
                      minServiceCount: 0
                    """.formatted(TASK), ServiceTask.class)).inNamespace(NAMESPACE).create();
            HttpResponse<String> created = api.call("POST", BACKUPS, api.admin(), null);
            assertThat(created.statusCode()).as(created.body()).isEqualTo(202);
            id = ApiClient.json(created).get("id").asText();
            await("sauvegarde du réseau", Duration.ofMinutes(3), () -> !backups(api).at("/operation/running").asBoolean());
            assertThat(backups(api).at("/operation/error").isNull()).as(backups(api).toString()).isTrue();

            assertThat(api.call("DELETE", FILE, api.admin(), null).statusCode()).isLessThan(300);
            CLIENT.resource(task()).delete();
            await("task supprimée", Duration.ofMinutes(1), () -> task() == null);
            assertThat(api.call("POST", BACKUPS + "/" + id + "/restore", api.admin(), null).statusCode()).isEqualTo(202);
        }
        await("task restaurée par le controller redémarré", Duration.ofMinutes(4), () -> task() != null);
        assertThat(task().getSpec().memoryMb).isEqualTo(777);
        await("template restauré", Duration.ofMinutes(3), () -> {
            try (ApiClient api = new ApiClient()) {
                return "avant".equals(api.call("GET", FILE, api.admin(), null).body());
            } catch (AssertionError | Exception e) {
                return false; // le controller redémarre
            }
        });
        CLIENT.resource(task()).delete();
        try (ApiClient api = new ApiClient()) {
            assertThat(backups(api).get("backups")).as("la sauvegarde et celle de l'état remplacé").hasSizeGreaterThanOrEqualTo(2);
            for (JsonNode b : backups(api).get("backups")) {
                api.call("DELETE", BACKUPS + "/" + b.get("id").asText(), api.admin(), null);
            }
            api.call("DELETE", FILE, api.admin(), null);
        }
    }
}
