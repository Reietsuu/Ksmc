# Proposal

## Why

Un seul controller travaille à la fois : sur un grand réseau, les réconciliations (centaines de services, préparation des
logiciels, tasks qui montent et descendent) passent toutes par un seul processus. Le propriétaire demande des controllers actifs
en parallèle.

## What Changes

- `controller.workers` : Deployment de controllers « workers » (même image, `KSMC_ROLE=worker`).
- Répartition par Leases `ksmc-member-<pod>` et hachage de rendez-vous du type et du nom de chaque ressource : CloudService,
  ServiceTask, ServiceGroup, SoftwareDefinition. Le controller actif est membre lui aussi.
- Le controller actif garde l'API, les modules, les sauvegardes, le registre des joueurs, l'authentification NATS des services.
- Un module qui fournit une extension de services rend le controller actif exclusif.

## Capabilities

### Modified Capabilities
- `high-availability` : travail réparti.

## Impact

- Controller (`shard/`, mode worker, reconcilers, BridgeHub), chart (Deployment partagé, droit `delete` sur les Leases), docs.
  Aucune dépendance nouvelle. Sans workers : comportement et rendu du chart inchangés.
