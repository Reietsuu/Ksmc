# File à l'entrée du réseau et groupes d'amis

## Why
Quand tous les lobbies sont pleins, un nouveau joueur est refusé. Et des amis qui veulent jouer ensemble doivent rejoindre le même serveur un
par un, au risque d'être séparés par la file d'attente.

## What Changes
- File d'attente : `waitingTask`, une task où patientent les joueurs qui arrivent quand les lobbies sont pleins ; page du dashboard.
- Module intégré `party` : groupes d'amis, dont les membres suivent le chef. La file leur trouve des places ensemble.

## Capabilities
### New Capabilities
- `player-party` : groupes d'amis.
### Modified Capabilities
- `player-queue` : entrée du réseau, places groupées.
- `messaging` : bucket signé `party`.

## Impact
Nouveau `ksmc-module-party`, module `queue`, bridges des proxies, `docs/PARTY.md` et `docs/QUEUE.md`.
