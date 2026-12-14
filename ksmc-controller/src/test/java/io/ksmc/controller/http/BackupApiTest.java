package io.ksmc.controller.http;

import static io.ksmc.controller.http.ApiTestServer.json;
import static org.assertj.core.api.Assertions.assertThat;

import io.fabric8.kubernetes.api.model.ObjectMetaBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.server.mock.EnableKubernetesMockClient;
import io.ksmc.api.model.CloudService;
import io.ksmc.api.model.CloudServiceSpec;
import io.ksmc.api.model.CloudServiceStatus;
import io.ksmc.controller.backup.BackupManager;
import io.ksmc.controller.reconciler.EventRecorder;
import io.ksmc.controller.storage.FileArtifactStorage;
import java.io.ByteArrayInputStream;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@EnableKubernetesMockClient(crud = true)
class BackupApiTest {
    static final String BASE = "/api/v1/services/survie-1/backups";
    KubernetesClient client;
    @TempDir
    Path tmp;
    ApiTestServer api;
    BackupManager backups;

    @BeforeEach
    void setUp() throws Exception {
        FileArtifactStorage storage = new FileArtifactStorage(tmp);
        storage.write("backups/test/survie-1/20261201-030000.zip", new ByteArrayInputStream("archive".getBytes()));
        storage.write("backups/test/supprime-1/20261201-030000.zip", new ByteArrayInputStream("x".getBytes()));
        AuditLog audit = new AuditLog(null, "test", Clock.systemUTC(), List::of);
        backups = new BackupManager(client, storage, (s, c) -> "ok", new EventRecorder(client), ok -> { }, Clock.systemUTC());
        api = new ApiTestServer(client, List.of(new BackupApi(client, "test", backups, audit)), audit);
        service("survie-1", true);
        service("lobby-1", false);
    }

    @AfterEach
    void tearDown() {
        api.close();
    }

    void service(String name, boolean isStatic) {
        CloudService svc = new CloudService();
        svc.setMetadata(new ObjectMetaBuilder().withName(name).withNamespace("test").build());
        svc.setSpec(new CloudServiceSpec());
        svc.getSpec().staticService = isStatic;
        svc.setStatus(new CloudServiceStatus());
        svc.getStatus().phase = CloudServiceStatus.Phase.Running;
        client.resource(svc).create();
    }

    @Test
    void viewersOnlyList() {
        HttpResponse<String> list = api.call("GET", BASE, api.viewer, null);
        assertThat(list.statusCode()).isEqualTo(200);
        assertThat(json(list).at("/backups/0").toString())
                .isEqualTo("{\"id\":\"20261201-030000\",\"created\":\"2026-12-01T03:00:00Z\",\"size\":7,\"type\":\"scheduled\"}");
        assertThat(api.call("GET", BASE + "/20261201-030000", api.viewer, null).statusCode()).isEqualTo(403);
        assertThat(api.call("POST", BASE, api.viewer, null).statusCode()).isEqualTo(403);
        assertThat(api.call("DELETE", BASE + "/20261201-030000", api.viewer, null).statusCode()).isEqualTo(403);
        assertThat(api.call("POST", BASE + "/20261201-030000/restore", api.viewer, null).statusCode()).isEqualTo(403);
    }

    @Test
    void operatorsCreateDownloadRestoreAndDelete() {
        HttpResponse<String> created = api.call("POST", BASE, api.operator, null);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(202);
        assertThat(json(created).get("id").asText()).endsWith("-manual");
        assertThat(json(api.call("POST", BASE, api.operator, null)).get("code").asText()).isEqualTo("BackupRunning");

        HttpResponse<String> zip = api.call("GET", BASE + "/20261201-030000", api.operator, null);
        assertThat(zip.body()).isEqualTo("archive");
        assertThat(zip.headers().firstValue("Content-Disposition").orElse("")).contains("survie-1-20261201-030000.zip");

        assertThat(api.call("POST", BASE + "/20261201-030000/restore", api.operator, null).statusCode()).isEqualTo(202);
        assertThat(json(api.call("GET", BASE, api.operator, null)).get("restoring").asText()).isEqualTo("20261201-030000");
        assertThat(api.call("DELETE", BASE + "/20261201-030000", api.operator, null).statusCode()).isEqualTo(409);
    }

    @Test
    void errorsAreExplicit() {
        HttpResponse<String> dynamic = api.call("POST", "/api/v1/services/lobby-1/backups", api.operator, null);
        assertThat(dynamic.statusCode()).isEqualTo(409);
        assertThat(json(dynamic).get("code").asText()).isEqualTo("NotStatic");
        assertThat(api.call("GET", "/api/v1/services/absent-1/backups", api.operator, null).statusCode()).isEqualTo(404);
        assertThat(api.call("GET", BASE + "/n-importe-quoi", api.operator, null).statusCode()).isEqualTo(400);
        assertThat(api.call("GET", BASE + "/20200101-000000", api.operator, null).statusCode()).isEqualTo(404);
    }

    @Test
    void backupsOfADeletedServiceStayAvailable() {
        String base = "/api/v1/services/supprime-1/backups";
        assertThat(json(api.call("GET", base, api.operator, null)).get("backups")).hasSize(1);
        assertThat(api.call("GET", base + "/20261201-030000", api.operator, null).statusCode()).isEqualTo(200);
        assertThat(api.call("DELETE", base + "/20261201-030000", api.operator, null).statusCode()).isEqualTo(204);
    }
}
