# Proposal

## Why

NATS refuse à un service de publier un événement cloud ou d'écrire dans le bucket `services`. Mais un service peut faire écrire le
serveur NATS à sa place : la lecture directe d'un message JetStream répond sur le sujet de son choix. Un plugin malveillant peut ainsi annoncer un faux
événement aux modules, ou donner aux proxies une fausse adresse de serveur.

## What Changes

- Le controller signe les événements cloud et les entrées du bucket `services`, avec la clé qui signe déjà les permissions.
- Bridges, modules et API d'événements ignorent ce qui n'est pas signé, altéré ou rejoué.
- Les services déjà démarrés continuent de fonctionner sans redémarrer.

**Hors périmètre** : le bucket `players`, écrit par les proxies, qui n'ont pas de clé.

## Capabilities

### Modified Capabilities
- `messaging` : événements cloud et bucket `services` signés.

## Impact

- `ksmc-messaging-nats` (signature et vérification, Java 8), `ksmc-controller`, `ksmc-bridge-common`.
- Aucune dépendance nouvelle, aucun changement du chart.
