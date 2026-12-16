package io.ksmc.controller.http;

import static io.ksmc.controller.http.ApiTestServer.json;
import static org.assertj.core.api.Assertions.assertThat;

import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.server.mock.EnableKubernetesMockClient;
import io.ksmc.controller.backup.NetworkBackups;
import io.ksmc.controller.storage.FileArtifactStorage;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@EnableKubernetesMockClient(crud = true)
class NetworkBackupApiTest {
    static final String BASE = "/api/v1/backups";
    KubernetesClient client;
    @TempDir
    Path data;

    @Test
    void onlyAdministratorsHaveAccess() throws Exception {
        AuditLog audit = new AuditLog(null, "test", Clock.systemUTC(), List::of);
        int[] restarts = new int[1];
        NetworkBackups backups = new NetworkBackups(client, "test", new FileArtifactStorage(data), data, ok -> { }, () -> restarts[0]++,
                Runnable::run, Clock.systemUTC());
        try (ApiTestServer api = new ApiTestServer(client, List.of(new NetworkBackupApi(backups, audit)), audit)) {
            for (String token : List.of(api.viewer, api.operator)) {
                assertThat(api.call("GET", BASE, token, null).statusCode()).isEqualTo(403);
                assertThat(api.call("POST", BASE, token, null).statusCode()).isEqualTo(403);
                assertThat(api.call("POST", BASE + "/upload", token, "x").statusCode()).isEqualTo(403);
                for (String call : List.of("GET ", "DELETE ")) {
                    assertThat(api.call(call.trim(), BASE + "/20261201-030000", token, null).statusCode()).isEqualTo(403);
                }
                assertThat(api.call("POST", BASE + "/20261201-030000/restore", token, null).statusCode()).isEqualTo(403);
            }
            HttpResponse<String> created = api.call("POST", BASE, api.admin, null);
            assertThat(created.statusCode()).as(created.body()).isEqualTo(202);
            String id = json(created).get("id").asText();
            HttpResponse<String> list = api.call("GET", BASE, api.admin, null);
            assertThat(json(list).at("/backups/0/id").asText()).isEqualTo(id);
            assertThat(json(list).at("/operation/running").asBoolean()).isFalse();
            assertThat(api.call("GET", BASE + "/" + id, api.admin, null).body()).startsWith("PK");
            assertThat(api.call("POST", BASE + "/upload", api.admin, "pas un zip").statusCode()).isEqualTo(400);
            assertThat(api.call("GET", BASE + "/..%2Fx", api.admin, null).statusCode()).isEqualTo(400);
            assertThat(api.call("POST", BASE + "/" + id + "/restore", api.admin, null).statusCode()).isEqualTo(202);
            assertThat(restarts[0]).isEqualTo(1);
            assertThat(api.call("DELETE", BASE + "/" + id, api.admin, null).statusCode()).isEqualTo(204);
            assertThat(api.call("DELETE", BASE + "/" + id, api.admin, null).statusCode()).isEqualTo(404);
        }
    }
}
