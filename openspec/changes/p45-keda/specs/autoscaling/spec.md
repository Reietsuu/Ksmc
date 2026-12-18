## ADDED Requirements

### Requirement: Métriques externes
Une task SHALL pouvoir être pilotée par un autoscaler externe (KEDA, HorizontalPodAutoscaler) par sa sous-ressource `scale`, qui règle
`minServiceCount`. L'autoscaling de Ksmc SHALL continuer à s'appliquer au-dessus de ce minimum.

#### Scenario: KEDA avec l'API REST
- **WHEN** un ScaledObject KEDA cible une task avec le scaler `metrics-api` sur `status.onlinePlayers` et `minReplicaCount: 2`
- **THEN** le ScaledObject est prêt et la task passe à deux services
