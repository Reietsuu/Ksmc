package io.ksmc.controller.metrics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.ksmc.controller.http.HttpServer;
import io.ksmc.controller.health.HealthRegistry;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator;
import io.opentelemetry.context.propagation.ContextPropagators;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class TracingTest {
    final InMemorySpanExporter spans = InMemorySpanExporter.create();
    final Tracing tracing = new Tracing(OpenTelemetrySdk.builder()
            .setTracerProvider(SdkTracerProvider.builder().addSpanProcessor(SimpleSpanProcessor.create(spans)).build())
            .setPropagators(ContextPropagators.create(W3CTraceContextPropagator.getInstance())).build());

    @Test
    void reconciliationsAreRootSpansWithTheResource() throws Exception {
        assertThat(tracing.reconcile("servicetaskreconciler", "reconcile", "prod", "lobby", () -> 42)).isEqualTo(42);
        assertThatThrownBy(() -> tracing.reconcile("cloudservicereconciler", "cleanup", "prod", "lobby-1", () -> {
            throw new IllegalStateException("boom");
        })).hasMessage("boom");
        List<SpanData> done = spans.getFinishedSpanItems();
        assertThat(done).extracting(SpanData::getName).containsExactly("reconcile servicetaskreconciler", "cleanup cloudservicereconciler");
        assertThat(done.get(0).getAttributes().get(Tracing.RESOURCE)).isEqualTo("lobby");
        assertThat(done.get(0).getAttributes().get(Tracing.NAMESPACE)).isEqualTo("prod");
        assertThat(done.get(1).getStatus().getStatusCode()).isEqualTo(StatusCode.ERROR);
        assertThat(done.get(1).getEvents()).extracting(e -> e.getName()).contains("exception");
    }

    @Test
    void apiRequestsContinueTheCallersTrace() throws Exception {
        ControllerMetrics metrics = new ControllerMetrics(new ControllerMetrics.ClusterView() {
            public List<io.ksmc.api.model.CloudService> services() {
                return List.of();
            }

            public List<io.ksmc.api.model.ServiceTask> tasks() {
                return List.of();
            }

            public List<io.ksmc.api.model.KsmcModule> modules() {
                return List.of();
            }
        }, Clock.systemUTC()).tracing(tracing);
        HttpServer server = new HttpServer(new HealthRegistry(), List.of(routes -> routes.get("/api/v1/things/{id}",
                ctx -> ctx.status(503).result("down"))), metrics);
        server.start(0);
        try {
            String parent = "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01";
            HttpResponse<String> r = HttpClient.newHttpClient().send(HttpRequest.newBuilder(
                    URI.create("http://localhost:" + server.port() + "/api/v1/things/7")).header("traceparent", parent).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(r.statusCode()).isEqualTo(503);
            HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://localhost:" + server.port() + "/healthz")).build(),
                    HttpResponse.BodyHandlers.ofString());
        } finally {
            server.close();
        }
        List<SpanData> done = spans.getFinishedSpanItems();
        assertThat(done).as("pas de span hors de /api").hasSize(1);
        SpanData span = done.getFirst();
        assertThat(span.getName()).isEqualTo("GET /api/v1/things/{id}");
        assertThat(span.getKind()).isEqualTo(SpanKind.SERVER);
        assertThat(span.getTraceId()).isEqualTo("0af7651916cd43dd8448eb211c80319c");
        assertThat(span.getParentSpanId()).isEqualTo("b7ad6b7169203331");
        assertThat(span.getAttributes().get(Tracing.STATUS)).isEqualTo(503L);
        assertThat(span.getStatus().getStatusCode()).isEqualTo(StatusCode.ERROR);
        assertThat(Tracing.fromEnvironment(Map.of())).isNotNull();
    }
}
