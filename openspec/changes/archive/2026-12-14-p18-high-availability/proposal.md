# Proposal

## Why

Un seul controller et un seul NATS font tourner Ksmc. Si leur nœud tombe, les joueurs connectés restent en jeu, mais plus
rien ne démarre, ne se répare ni ne s'administre avant que Kubernetes replace le Pod (5 minutes par défaut, jamais si
le volume est lié au nœud). `controller.replicas: 2` est accepté par le chart mais lance deux controllers actifs qui se
contredisent.

## What Changes

- **Un controller actif, les autres en attente** : un verrou Kubernetes (Lease) désigne l'actif ; un remplaçant prend le
  relais en quelques secondes si l'actif s'arrête ou perd l'accès à l'API.
- **Le verrou est toujours utilisé**, même avec un seul réplica : `kubectl scale` ne peut plus lancer deux actifs.
- **Chart** : le Service vise l'actif, mise à jour progressive, répartition sur les nœuds, budget d'interruption, mode
  d'accès du volume et volume existant configurables, `values-ha.yaml` prêt à l'emploi.
- **NATS en cluster** : streams et buckets répliqués selon la taille du cluster NATS.

**Hors périmètre** : plusieurs controllers actifs à la fois (répartition de charge) ; stockage partagé fourni par Ksmc ;
conversion sans perte d'un NATS seul en cluster NATS.
**Laissé ouvert** : stockage S3 par un module `ArtifactStorage`, qui supprimerait le besoin d'un volume partagé.

## Capabilities

### New Capabilities
- `high-availability` : élection, bascule, NATS répliqué.

### Modified Capabilities
- `deployment` : réglages du chart pour la haute disponibilité.

## Impact

- `ksmc-controller` : `leader/` (élection, attente), démarrage retardé jusqu'à l'élection, `KSMC_POD_NAME`, `KSMC_NATS_REPLICAS`.
- `ksmc-messaging-nats` : nombre de réplicas des streams et buckets.
- Chart, `scripts/e2e-ha.sh` (appelé par la suite e2e existante), documentation. Aucune dépendance nouvelle.
