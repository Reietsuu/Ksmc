# Design

## Decisions

1. **Points d'accroche existants** : `Metrics.timeControllerExecution` de JOSDK (déjà utilisé pour les métriques) entoure chaque
   réconciliation ; le `before` de Javalin et le `requestLogger` (déjà utilisé pour la durée des requêtes) ouvrent et ferment le span de requête.
2. **SDK dans le controller, pas l'agent Java** : l'agent (~20 Mo) instrumenterait tout, mais ne connaît pas les réconciliations et alourdirait l'image.
3. **Désactivé par défaut** : sans `OTEL_SDK_DISABLED=false` (posé par le chart avec `tracing.enabled`), un `OpenTelemetry.noop()`.
4. **Configuration standard** : variables `OTEL_*` lues par l'autoconfiguration du SDK ; le chart n'en expose que les courantes.
5. **Échantillonnage** `parentbased_traceidratio` : un appelant qui envoie `traceparent` garde sa décision.

## Dependencies

- `io.opentelemetry:opentelemetry-api`, `opentelemetry-sdk-extension-autoconfigure`, `opentelemetry-exporter-otlp` (1.69.1) : l'API
  et le SDK de référence d'OpenTelemetry, sans équivalent dans les dépendances actuelles (Micrometer ne fait que des métriques ici).
- `opentelemetry-exporter-sender-jdk` à la place de l'envoi par OkHttp (exclu) : le client HTTP du JDK suffit, sans OkHttp ni Okio.
- Test : `opentelemetry-sdk-testing` (exporteur en mémoire).

## Risks / Trade-offs

- Pas de spans pour les appels à l'API Kubernetes ni à NATS (il faudrait l'agent ou une instrumentation de fabric8/jnats).
- Pas d'essai avec un vrai collecteur en CI : le test unitaire passe par un vrai serveur HTTP et un exporteur en mémoire.
