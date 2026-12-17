# Design

## Decisions

1. **Pas d'intégration dans le controller** : KEDA écrit `minServiceCount` par la sous-ressource `scale`, comme `kubectl scale`.
   L'autoscaling intégré reste actif et peut demander plus. Ni dépendance ni SPI nouvelle.
2. **Métrique sans Prometheus** : le scaler `metrics-api` de KEDA lit `status.onlinePlayers` sur l'API REST (`GET /api/v1/tasks/<task>`),
   avec un jeton d'API (TriggerAuthentication, `authMode: bearer`). Toujours présent dans le statut (0 sans joueur).
3. **Essai** : la CI installe le chart KEDA (version figée, 2.21.2) seulement dans son cluster kind, partie `procedures`. Pas une dépendance de Ksmc.

## Risks / Trade-offs

- `maxReplicaCount` au-dessus de `maxServiceCount` : Kubernetes refuse la modification et KEDA le signale dans ses événements.
- Deux décideurs (KEDA pour le minimum, Ksmc au-dessus) : documenté.
