package io.ksmc.controller.http;

import static io.ksmc.controller.http.ApiTestServer.json;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.server.mock.EnableKubernetesMockClient;
import io.fabric8.kubernetes.client.utils.Serialization;
import io.ksmc.api.model.SoftwareDefinition;
import io.ksmc.api.spi.ArtifactPlan;
import io.ksmc.api.spi.SoftwareResolver;
import io.ksmc.controller.software.JdkResolverContext;
import io.ksmc.controller.software.SoftwareCatalog;
import io.ksmc.controller.software.UploadResolver;
import io.ksmc.controller.storage.FileArtifactStorage;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@EnableKubernetesMockClient(crud = true)
class SoftwareArtifactsApiTest {
    KubernetesClient client;
    @TempDir
    Path tmp;
    FileArtifactStorage storage;
    SoftwareCatalog catalog;
    ApiTestServer api;
    String ns;

    @BeforeEach
    void setUp() throws Exception {
        ns = client.getNamespace();
        storage = new FileArtifactStorage(tmp);
        catalog = new SoftwareCatalog(new JdkResolverContext(), Clock.systemUTC());
        catalog.register(new UploadResolver(storage));
        AuditLog audit = new AuditLog(null, "test", Clock.systemUTC(), List::of);
        api = new ApiTestServer(client, List.of(new SoftwareArtifactsApi(client, ns, storage, catalog, audit)), audit);
        client.resources(SoftwareDefinition.class).inNamespace(ns).resource(definition("mon-spigot", "upload", "")).create();
        client.resources(SoftwareDefinition.class).inNamespace(ns).resource(definition("mon-fork", "git",
                "{url: 'https://example.org/fork.git', versions: '1.21.4'}")).create();
    }

    @AfterEach
    void tearDown() {
        api.close();
    }

    static SoftwareDefinition definition(String name, String type, String params) {
        return Serialization.unmarshal("""
                apiVersion: ksmc.io/v1
                kind: SoftwareDefinition
                metadata: {name: %s}
                spec:
                  environment: server
                  family: spigot
                  resolver: {type: %s%s}
                """.formatted(name, type, params.isEmpty() ? "" : ", params: " + params), SoftwareDefinition.class);
    }

    HttpResponse<String> put(String path, String token, byte[] body) throws Exception {
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + api.server.port() + path))
                .header("Authorization", "Bearer " + token)
                .PUT(HttpRequest.BodyPublishers.ofByteArray(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    SoftwareDefinition get(String name) {
        return client.resources(SoftwareDefinition.class).inNamespace(ns).withName(name).get();
    }

    @Test
    void uploadedJarsAreListedResolvedAndRemoved() throws Exception {
        assertThat(put("/api/v1/software/mon-spigot/uploads/1.21.4", api.viewer, new byte[] {1}).statusCode()).isEqualTo(403);
        assertThat(put("/api/v1/software/mon-spigot/uploads/1.21.4", api.admin, new byte[] {1, 2, 3}).statusCode())
                .isEqualTo(201);
        assertThat(put("/api/v1/software/mon-spigot/uploads/..", api.admin, new byte[] {1}).statusCode()).isIn(400, 404);
        assertThat(put("/api/v1/software/mon-fork/uploads/1.21.4", api.admin, new byte[] {1}).statusCode()).isEqualTo(409);

        HttpResponse<String> list = api.call("GET", "/api/v1/software/mon-spigot/uploads", api.viewer, null);
        assertThat(list.statusCode()).isEqualTo(200);
        assertThat(json(list).findValuesAsText("version")).containsExactly("1.21.4");
        assertThat(json(list).findValues("size").getFirst().asLong()).isEqualTo(3);

        var resolved = catalog.resolve(get("mon-spigot"), "latest");
        assertThat(resolved.version()).isEqualTo("1.21.4");
        ArtifactPlan.Download plan = (ArtifactPlan.Download) resolved.plan();
        assertThat(storage.exists("artifacts/" + plan.cacheKey())).isTrue();
        assertThatThrownBy(() -> catalog.resolve(get("mon-spigot"), "1.20.1"))
                .isInstanceOf(SoftwareResolver.VersionNotFoundException.class);

        assertThat(api.call("DELETE", "/api/v1/software/mon-spigot/uploads/1.21.4", api.admin, null).statusCode())
                .isEqualTo(204);
        assertThat(UploadResolver.uploaded(storage, ns, "mon-spigot")).isEmpty();
    }

    @Test
    void rebuildForgetsTheCachedArtifact() throws Exception {
        String key = "artifacts/" + catalog.resolve(get("mon-fork"), "1.21.4").plan().cacheKey();
        assertThat(key).startsWith("artifacts/git/" + ns + "/mon-fork/1.21.4-");
        storage.write(key, new ByteArrayInputStream(new byte[] {1}));
        HttpResponse<String> r = api.call("POST", "/api/v1/software/mon-fork/rebuild/latest", api.admin, null);
        assertThat(r.statusCode()).as(r.body()).isEqualTo(202);
        assertThat(json(r).get("version").asText()).isEqualTo("1.21.4");
        assertThat(json(r).get("forgotten").asBoolean()).isTrue();
        assertThat(storage.exists(key)).isFalse();
        assertThat(api.call("POST", "/api/v1/software/mon-spigot/rebuild/1.0", api.admin, null).statusCode()).isEqualTo(409);
    }
}
