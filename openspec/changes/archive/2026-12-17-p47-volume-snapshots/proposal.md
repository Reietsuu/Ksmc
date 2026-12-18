# Proposal

## Why

Une archive de fichiers d'un grand monde prend du temps et de la place. Un snapshot CSI se prend en quelques secondes et se restaure
d'un bloc, quand le stockage du cluster le permet.

## What Changes

- `spec.backup.volumeSnapshots` : snapshot du volume de chaque service statique, au même horaire que les sauvegardes, avec rétention.
  `spec.backup.archives: false` pour ne garder que les snapshots.
- Le serveur suspend ses écritures pendant la prise (wrapper : `save-off`, `save-all flush`), avec reprise automatique.
- Snapshot manuel, liste, suppression et restauration par l'API et la CLI (`ksmc service snapshot`).

## Capabilities

### Modified Capabilities
- `service-backups` : snapshots de volume.

## Impact

- `ksmc-api` (CRD), `ksmc-wire` (commandes), `ksmc-wrapper`, `ksmc-controller`, `ksmc-cli`, chart (RBAC `volumesnapshots`), docs.
