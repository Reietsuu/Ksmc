# Proposal

## Why

Le bucket `players` dit qui est en ligne et sur quel proxy. C'est la dernière donnée qu'un plugin malveillant peut falsifier, en la faisant
écrire par NATS à sa place : bloquer la connexion d'un joueur (« déjà connecté »), le faire passer pour hors ligne, ou inventer des joueurs.

## What Changes

- Chaque proxy signe les entrées de ses joueurs avec une clé créée à son démarrage. Le controller publie ces clés dans le registre des
  services, déjà signé.
- Proxies, modules, API et plugins ignorent les entrées fausses, altérées ou recopiées, et les fausses suppressions.
- Les proxies déjà démarrés continuent de fonctionner ; ils sont protégés après leur redémarrage.

## Capabilities

### Modified Capabilities
- `messaging` : registre des joueurs signé.

## Impact

- `ksmc-messaging-nats`, `ksmc-wire` (un champ dans deux messages), `ksmc-bridge-common`, `ksmc-controller`.
- Aucune dépendance nouvelle, aucun changement du chart ni des CRDs.
