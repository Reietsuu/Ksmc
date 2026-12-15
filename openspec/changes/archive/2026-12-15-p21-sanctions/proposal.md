# Proposal

## Why

Un réseau public doit pouvoir écarter un joueur ou le faire taire partout à la fois. Aujourd'hui un bannissement posé sur un serveur
jetable disparaît avec lui et ne vaut pas pour les autres.

## What Changes

- **Module intégré `sanctions`** (désactivé par défaut) : bannissements et mutes, temporaires ou définitifs, avec motif, auteur et
  historique conservé. API REST, CLI et page du dashboard.
- **Proxies** : refus à la connexion, expulsion immédiate d'un joueur banni, commandes `/ban`, `/unban`, `/mute`, `/unmute` et
  `/sanctions`.
- **Serveurs** : chat et messages privés bloqués pour un joueur mute.
- **Demandes prouvées** : un module peut recevoir d'un service des demandes dont NATS garantit l'émetteur ; seul un proxy peut
  sanctionner.

**Hors périmètre** : bannissement par adresse IP (donnée personnelle, peu fiable) ; signalements entre joueurs ; avertissements ;
import des listes `banned-players.json`.

## Capabilities

### New Capabilities
- `player-sanctions` : bannissements et mutes du réseau, et leur historique.

### Modified Capabilities
- `messaging` : bucket `sanctions` en lecture seule, sujets de demande par service.
- `module-system` : demandes d'un service à un module.

## Impact

- Nouveau module Gradle `ksmc-module-sanctions`, embarqué dans l'image du controller.
- `ksmc-wire`, `ksmc-api` (`ModuleContext.serviceRequests`, `KnownPlayers`), `ksmc-messaging-nats`, `ksmc-controller`, tous les bridges.
- Aucune dépendance nouvelle. Sans le module, rien ne change : les commandes `/ban` des serveurs restent celles de Minecraft.
