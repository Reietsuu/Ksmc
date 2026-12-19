package io.ksmc.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.ksmc.client.Body;
import io.ksmc.client.EventFilter;
import io.ksmc.client.EventListener;
import io.ksmc.client.KsmcApiException;
import io.ksmc.client.KsmcClient;
import io.ksmc.client.KsmcJson;
import io.ksmc.client.Subscription;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Le client Java ({@code ksmc-client}) contre un vrai controller. */
class KsmcClientE2eTest {
    static final String TEMPLATE = "e2ec-tpl";
    static final String STORE = "e2ec/tpl";
    static final String VIEWER = "e2ec-viewer";

    static ApiClient api;
    static KsmcClient ksmc;

    @BeforeAll
    static void setUp() {
        api = new ApiClient();
        ksmc = KsmcClient.builder(api.base()).token(api.admin()).build();
    }

    @AfterAll
    static void tearDown() throws Exception {
        for (Runnable cleanup : List.<Runnable>of(() -> ksmc.templates().delete(TEMPLATE),
                () -> ksmc.templates().deleteFile(STORE, "plugins"), () -> ksmc.accounts().delete(VIEWER))) {
            try {
                cleanup.run();
            } catch (KsmcApiException ignored) {
                // déjà supprimé
            }
        }
        ksmc.close();
        api.close();
    }

    @Test
    void credentialsOpenTheSessionAlone() {
        KsmcClient c = KsmcClient.builder(api.base()).credentials("admin", ApiClient.ADMIN_PASSWORD).build();
        assertThat(KsmcJson.string(c.auth().me(), "name")).isEqualTo("admin");
        assertThat(c.players().list()).isNotNull();
    }

    @Test
    void resourcesWithOptimisticConcurrency() {
        JsonObject created = ksmc.templates().create(JsonParser.parseString(
                "{\"metadata\":{\"name\":\"" + TEMPLATE + "\"},\"spec\":{\"storage\":{\"path\":\"" + STORE + "\"}}}")
                .getAsJsonObject());
        String version = KsmcJson.resourceVersion(created);
        assertThat(version).isNotBlank();

        JsonObject labelled = ksmc.templates().patch(TEMPLATE,
                JsonParser.parseString("{\"metadata\":{\"labels\":{\"e2e\":\"client\"}}}").getAsJsonObject(), version);
        assertThat(KsmcJson.string(labelled, "metadata", "labels", "e2e")).isEqualTo("client");
        assertThatThrownBy(() -> ksmc.templates().replace(TEMPLATE, created, version))
                .isInstanceOfSatisfying(KsmcApiException.class, e -> assertThat(e.code()).isEqualTo("Conflict"));

        assertThat(ksmc.templates().listAll()).extracting(KsmcJson::name).contains(TEMPLATE);
        ksmc.templates().delete(TEMPLATE);
        assertThat(ksmc.templates().exists(TEMPLATE)).isFalse();
    }

    @Test
    void templateFilesAndArchive() throws Exception {
        ksmc.templates().writeFile(STORE, "plugins/a b.txt", Body.of("salut"));
        assertThat(new String(ksmc.templates().readFile(STORE, "plugins/a b.txt"), StandardCharsets.UTF_8))
                .isEqualTo("salut");
        assertThat(ksmc.templates().files(STORE).toString()).contains("a b.txt");

        ksmc.templates().renameFile(STORE, "plugins/a b.txt", "plugins/c.txt");
        assertThat(new String(ksmc.templates().readFile(STORE, "plugins/c.txt"), StandardCharsets.UTF_8))
                .isEqualTo("salut");
        try (InputStream in = ksmc.templates().downloadArchive(STORE); ZipInputStream zip = new ZipInputStream(in)) {
            assertThat(zip.getNextEntry()).isNotNull();
        }
        ksmc.templates().deleteFile(STORE, "plugins/c.txt");
        assertThatThrownBy(() -> ksmc.templates().readFile(STORE, "plugins/c.txt"))
                .isInstanceOfSatisfying(KsmcApiException.class, e -> assertThat(e.status()).isEqualTo(404));
    }

    @Test
    void viewerGetsATypedForbidden() {
        ksmc.accounts().create(VIEWER, "e2ec-viewer-password", List.of("viewer"), false);
        try {
            KsmcClient viewer = KsmcClient.builder(api.base()).credentials(VIEWER, "e2ec-viewer-password").build();
            assertThat(viewer.services().list()).isNotNull();
            assertThatThrownBy(() -> viewer.services().delete("e2ec-absent"))
                    .isInstanceOfSatisfying(KsmcApiException.class, e -> {
                        assertThat(e.status()).isEqualTo(403);
                        assertThat(e.code()).isEqualTo("Forbidden");
                    });
        } finally {
            ksmc.accounts().delete(VIEWER);
        }
    }

    @Test
    void eventsOverSseAndWebSocket() throws Exception {
        CountDownLatch sse = new CountDownLatch(1);
        CountDownLatch ws = new CountDownLatch(1);
        try (Subscription a = ksmc.events().stream(EventFilter.all(), listener(sse));
                Subscription b = ksmc.events().socket(EventFilter.all(), listener(ws))) {
            assertThat(sse.await(30, TimeUnit.SECONDS)).as("SSE connecté").isTrue();
            assertThat(ws.await(30, TimeUnit.SECONDS)).as("WebSocket connecté").isTrue();
            assertThat(a.isOpen()).isTrue();
            assertThat(b.isOpen()).isTrue();
        }
    }

    private static EventListener listener(CountDownLatch connected) {
        return new EventListener() {
            @Override
            public void onEvent(JsonObject event) {
            }

            @Override
            public void onConnected() {
                connected.countDown();
            }
        };
    }
}
