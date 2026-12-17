# Proposal

## Why

Chaque sauvegarde planifiée contient tous les fichiers du service. Pour un monde de 10 Go et `keep: 7`, il faut 70 Go sur le volume du
controller, et autant sur S3, alors que peu de fichiers changent d'un jour à l'autre.

## What Changes

- Nouveau réglage `spec.backup.fullEvery` : une sauvegarde planifiée complète toutes les N, les autres ne gardent que les fichiers modifiés
  depuis cette complète. Défaut 1 : toutes complètes, comme aujourd'hui.
- Lister, télécharger et restaurer ne changent pas : l'archive servie est toujours entière.

**Hors périmètre** : réduire le trafic entre le serveur et le controller ; sauvegardes du réseau, déjà petites ; sauvegardes manuelles,
toujours complètes.

## Capabilities

### Modified Capabilities
- `service-backups` : sauvegardes incrémentales.

## Impact

- `ksmc-api` (un champ de CRD), `ksmc-controller`, CLI et dashboard (type affiché). Le wrapper ne change pas : pas de redémarrage des services.
- Aucune dépendance nouvelle.
