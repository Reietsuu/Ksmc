# Sauvegarde du réseau

## Why
Les sauvegardes existantes couvrent les mondes des services statiques. Les templates, les données des modules (permissions, sanctions,
panneaux) et la configuration (tasks, groupes...) seraient perdus avec le cluster.

## What Changes
- Sauvegarde du réseau dans une archive, à la demande ou planifiée (`backups.network` du chart), copiée hors du cluster si la copie est réglée.
- Restauration complète depuis le dashboard ou la CLI, y compris dans un nouveau cluster et depuis une archive téléchargée.

## Capabilities
### Modified Capabilities
- `service-backups` : sauvegarde du réseau.

## Impact
`ksmc-controller`, CLI (`ksmc backup`), dashboard (page Sauvegardes), chart. Nouvelle permission `ksmc.network.backup` (rôle `admin`).
