# Proposal

## Why

L'autoscaling de Ksmc suit le remplissage des services et des horaires. Certains réseaux veulent suivre d'autres signaux
(file d'attente, métrique d'un jeu, heure d'un événement) : KEDA les connaît déjà.

## What Changes

- Une task peut être pilotée par KEDA : la sous-ressource `scale` existante règle `minServiceCount`.
- Documentation (métrique par Prometheus ou par l'API REST avec un jeton) et essai sur cluster avec KEDA installé.

## Capabilities

### Modified Capabilities
- `autoscaling` : métriques externes avec KEDA.

## Impact

- Pas de code Java : la sous-ressource `scale` existait. Script `scripts/e2e-keda.sh` (installe le chart KEDA dans le cluster de la CI), docs.
