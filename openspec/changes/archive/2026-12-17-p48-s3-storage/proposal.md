# Proposal

## Why

Templates, logiciels téléchargés et sauvegardes grossissent sur le volume du controller, qu'il faut agrandir et sauvegarder à part.
Un bucket S3 est extensible, souvent répliqué, et déjà utilisé pour la copie des sauvegardes.

## What Changes

- Valeurs `storage.s3.*` du chart : le stockage principal du controller devient un bucket compatible S3.
- Premier démarrage avec S3 : templates du volume envoyés dans le bucket puis retirés ; sauvegardes recopiées en arrière-plan.
- La sauvegarde du réseau lit les templates dans le bucket et les y renvoie à la restauration.

## Capabilities

### Modified Capabilities
- `service-templates` : stockage S3.

## Impact

- `ksmc-controller` (choix du stockage, migration, sauvegarde du réseau), chart, docs. Le volume reste pour les données des modules.
