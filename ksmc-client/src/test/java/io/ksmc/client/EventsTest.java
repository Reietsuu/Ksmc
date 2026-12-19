package io.ksmc.client;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonObject;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class EventsTest {

    @ParameterizedTest
    @ValueSource(strings = {"urlconnection", "jdk"})
    void sseResumesAfterTheLastEventWhenCut(String transport) throws Exception {
        try (FakeController api = new FakeController()) {
            AtomicInteger connections = new AtomicInteger();
            List<String> lastIds = new CopyOnWriteArrayList<>();
            api.on("GET /api/v1/events/stream", (r, ex) -> {
                int n = connections.incrementAndGet();
                lastIds.add(String.valueOf(r.header("Last-Event-ID")));
                ex.getResponseHeaders().set("Content-Type", "text/event-stream");
                ex.sendResponseHeaders(200, 0);
                try (OutputStream out = ex.getResponseBody()) {
                    String body = n == 1
                            ? ": connected\n\nevent: service.started\nid: 1\ndata: {\"type\":\"service.started\",\"sequence\":1}\n\n"
                              + "event: service.stopped\nid: 2\ndata: {\"type\":\"service.stopped\",\n"
                              + "data: \"sequence\":2}\n\n"
                            : "id: 3\ndata: {\"type\":\"player.joined\",\"sequence\":3}\n\n";
                    out.write(body.getBytes(StandardCharsets.UTF_8));
                    out.flush();
                    if (n > 1) {
                        Thread.sleep(5_000); // reste ouvert : pas de 3e connexion pendant le test
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            Transport t = transport.equals("jdk") ? new JdkHttpTransport(5000) : new UrlConnectionTransport(5000);
            KsmcClient c = KsmcClient.builder(api.url()).token("t").transport(t).build();
            c.events().initialBackoffMillis = 10;
            List<String> types = new CopyOnWriteArrayList<>();
            CountDownLatch three = new CountDownLatch(3);

            Subscription s = c.events().stream(EventFilter.all().type("service.*").since(0), new EventListener() {
                @Override
                public void onEvent(JsonObject event) {
                    types.add(event.get("type").getAsString());
                    three.countDown();
                }
            });

            assertThat(three.await(10, TimeUnit.SECONDS)).isTrue();
            assertThat(types).containsExactly("service.started", "service.stopped", "player.joined");
            assertThat(lastIds).containsExactly("null", "2");
            assertThat(api.requests.get(0).rawQuery()).isEqualTo("type=service.*&since=0");
            assertThat(api.requests.get(1).rawQuery()).isEqualTo("type=service.*");
            s.close();
            assertThat(s.isOpen()).isFalse();
        }
    }

    @Test
    void forbiddenStopsTheStream() throws Exception {
        try (FakeController api = new FakeController()) {
            api.json("GET /api/v1/events/stream", 403, "{\"code\":\"Forbidden\",\"message\":\"non\",\"details\":{}}");
            KsmcClient c = KsmcClient.builder(api.url()).token("t").transport(new JdkHttpTransport(5000)).build();
            CountDownLatch failed = new CountDownLatch(1);
            Subscription s = c.events().stream(EventFilter.all(), new EventListener() {
                @Override
                public void onEvent(JsonObject event) {
                }

                @Override
                public void onError(Throwable error) {
                    if (error instanceof KsmcApiException e && e.status() == 403) {
                        failed.countDown();
                    }
                }
            });
            assertThat(failed.await(5, TimeUnit.SECONDS)).isTrue();
            Thread.sleep(100);
            assertThat(s.isOpen()).isFalse();
            assertThat(api.requests).hasSize(1);
        }
    }
}
