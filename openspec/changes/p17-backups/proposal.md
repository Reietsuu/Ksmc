# Proposal

## Why

Un service statique garde ses données (monde, joueurs, configuration) sur un seul volume. Rien ne protège
aujourd'hui d'un monde corrompu, d'un plugin qui casse tout ou d'un volume supprimé : `deployOnStop` et
`service deploy` n'écrivent qu'un template, sans historique, sans planification et sans retour en arrière.

## What Changes

- **`spec.backup` sur une task statique** : cron, fuseau, nombre de sauvegardes conservées, motifs exclus. Le
  controller lance la sauvegarde de chaque service en marche, sans l'arrêter.
- **Sauvegarde à la demande** d'un service statique en marche (REST, CLI, dashboard).
- **Historique** : lister, télécharger, supprimer les sauvegardes d'un service, y compris après sa suppression.
- **Restauration** : le service redémarre avec les fichiers de la sauvegarde choisie.
- Suivi : événements Kubernetes sur le service et métrique `ksmc_backups_total`.

**Hors périmètre** : snapshots de volumes CSI (le pilote de stockage doit les gérer, ce que k3s/kind ne font pas par
défaut) ; sauvegardes incrémentales ; sauvegarde des bases de données externes ; formulaire dashboard pour
`spec.backup` (l'éditeur YAML le permet).
**Laissé ouvert** : stockage distant (S3…) par un module qui fournit `ArtifactStorage` ; sauvegarde avant mise à jour.

## Capabilities

### New Capabilities
- `service-backups` : planification, cohérence, rétention et restauration des sauvegardes.

### Modified Capabilities
- `rest-api` : routes des sauvegardes.
- `cli` : `ksmc service backup`.
- `web-dashboard` : sauvegardes sur la page d'un service statique.

## Impact

- `ksmc-api` : `ServiceTaskSpec.backup` (+ CRD), annotation `ksmc.io/restore-backup`.
- `ksmc-wire` : `ServiceManifest.restore` ; commande de contrôle `ksmc:backup`.
- `ksmc-wrapper` : sauvegarde à chaud envoyée en flux, restauration à la préparation.
- `ksmc-controller` : `backup/` (gestionnaire, planificateur), routes publiques et internes.
- CLI, dashboard, OpenAPI, documentation. Aucune dépendance nouvelle.
- Les services démarrés avant la mise à jour du controller doivent redémarrer avant de pouvoir être sauvegardés.
