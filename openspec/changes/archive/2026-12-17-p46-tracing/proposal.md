# Proposal

## Why

Les métriques disent qu'une réconciliation ou une requête est lente, pas laquelle. Les traces OpenTelemetry le montrent,
et relient une requête du dashboard ou d'un outil à ce que le controller a fait.

## What Changes

- Spans OpenTelemetry pour chaque réconciliation et chaque requête `/api/...`, envoyés en OTLP. Désactivés par défaut.
- Valeurs `tracing.*` du chart.

## Capabilities

### Modified Capabilities
- `observability` : traçage.

## Impact

- `ksmc-controller` (dépendances OpenTelemetry), chart, docs.
