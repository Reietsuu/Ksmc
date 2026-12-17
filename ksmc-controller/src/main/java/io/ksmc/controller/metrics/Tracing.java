package io.ksmc.controller.metrics;

import io.javalin.http.Context;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Scope;
import io.opentelemetry.context.propagation.TextMapGetter;
import io.opentelemetry.sdk.autoconfigure.AutoConfiguredOpenTelemetrySdk;
import java.util.Map;
import java.util.concurrent.Callable;

/**
 * Traçage OpenTelemetry des réconciliations et des requêtes de l'API. Désactivé sauf si {@code OTEL_SDK_DISABLED=false}
 * (valeur {@code tracing.enabled} du chart) ; le reste se règle par les variables {@code OTEL_*} standard.
 */
public final class Tracing {
    static final AttributeKey<String> CONTROLLER = AttributeKey.stringKey("ksmc.controller");
    static final AttributeKey<String> OPERATION = AttributeKey.stringKey("ksmc.operation");
    static final AttributeKey<String> RESOURCE = AttributeKey.stringKey("ksmc.resource");
    static final AttributeKey<String> NAMESPACE = AttributeKey.stringKey("k8s.namespace.name");
    static final AttributeKey<String> METHOD = AttributeKey.stringKey("http.request.method");
    static final AttributeKey<String> ROUTE = AttributeKey.stringKey("http.route");
    static final AttributeKey<String> PATH = AttributeKey.stringKey("url.path");
    static final AttributeKey<Long> STATUS = AttributeKey.longKey("http.response.status_code");
    private static final String SPAN = "ksmc.span";
    private static final String SCOPE = "ksmc.scope";

    private static final TextMapGetter<Context> HEADERS = new TextMapGetter<>() {
        @Override
        public Iterable<String> keys(Context ctx) {
            return ctx.headerMap().keySet();
        }

        @Override
        public String get(Context ctx, String key) {
            return ctx == null ? null : ctx.header(key);
        }
    };

    private final OpenTelemetry otel;
    private final Tracer tracer;

    public Tracing(OpenTelemetry otel) {
        this.otel = otel;
        this.tracer = otel.getTracer("io.ksmc.controller");
    }

    /** Depuis l'environnement : no-op sauf {@code OTEL_SDK_DISABLED=false}. */
    public static Tracing fromEnvironment(Map<String, String> env) {
        if (!"false".equalsIgnoreCase(env.getOrDefault("OTEL_SDK_DISABLED", "true"))) {
            return new Tracing(OpenTelemetry.noop());
        }
        return new Tracing(AutoConfiguredOpenTelemetrySdk.initialize().getOpenTelemetrySdk());
    }

    public static Tracing noop() {
        return new Tracing(OpenTelemetry.noop());
    }

    /** Réconciliation (ou nettoyage) d'une ressource : span racine, attributs Ksmc et Kubernetes. */
    public <T> T reconcile(String controller, String operation, String namespace, String name, Callable<T> work) throws Exception {
        Span span = tracer.spanBuilder(operation + " " + controller).setSpanKind(SpanKind.INTERNAL).setNoParent()
                .setAttribute(CONTROLLER, controller).setAttribute(OPERATION, operation).setAttribute(RESOURCE, name)
                .setAttribute(NAMESPACE, namespace == null ? "" : namespace).startSpan();
        try (Scope ignored = span.makeCurrent()) {
            return work.call();
        } catch (Exception | Error e) {
            span.recordException(e);
            span.setStatus(StatusCode.ERROR, String.valueOf(e.getMessage()));
            throw e;
        } finally {
            span.end();
        }
    }

    /** Début d'une requête de l'API : reprend le contexte {@code traceparent} de l'appelant. */
    public void requestStarted(Context ctx) {
        if (!ctx.path().startsWith("/api/")) {
            return;
        }
        io.opentelemetry.context.Context parent = otel.getPropagators().getTextMapPropagator()
                .extract(io.opentelemetry.context.Context.root(), ctx, HEADERS);
        Span span = tracer.spanBuilder(ctx.method().name()).setParent(parent).setSpanKind(SpanKind.SERVER)
                .setAttribute(METHOD, ctx.method().name()).setAttribute(PATH, ctx.path()).startSpan();
        ctx.attribute(SPAN, span);
        ctx.attribute(SCOPE, span.makeCurrent());
    }

    /** Fin d'une requête : route, code de retour ; erreur au-delà de 499. */
    public void requestFinished(Context ctx, String route) {
        Span span = ctx.attribute(SPAN);
        if (span == null) {
            return;
        }
        Scope scope = ctx.attribute(SCOPE);
        if (scope != null) {
            try {
                scope.close();
            } catch (RuntimeException ignored) {
                // autre thread que celui du début (requête asynchrone) : le contexte n'y était pas
            }
        }
        int status = ctx.statusCode();
        span.updateName(ctx.method().name() + " " + route).setAttribute(ROUTE, route).setAttribute(STATUS, (long) status);
        if (status >= 500) {
            span.setStatus(StatusCode.ERROR);
        }
        span.end();
    }
}
