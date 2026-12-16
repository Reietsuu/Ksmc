# Copie des sauvegardes hors du cluster

## Why
Les sauvegardes sont sur le volume du controller, dans le même cluster que les données : perdre ce stockage peut faire perdre les serveurs
et leurs sauvegardes en même temps.

## What Changes
- Chaque sauvegarde est copiée en arrière-plan vers un stockage compatible S3 (`backups.offsite` du chart).
- Une sauvegarde absente du volume reste listée, téléchargeable et restaurable depuis sa copie.
- État de la copie dans l'API, la CLI et le dashboard ; événements, métriques et alerte.

## Capabilities
### Modified Capabilities
- `service-backups` : copie hors du cluster.

## Impact
`ksmc-controller` (stockage, sauvegardes), `ksmc-api` (`ArtifactStorage.sizes`, avec une implémentation par défaut), CLI, dashboard, chart.
Sans configuration, rien ne change.
