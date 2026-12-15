# Proposal

## Why

Un joueur qui vise un serveur plein est refusé et doit réessayer sans cesse ; la place va au plus rapide, pas au premier arrivé.

## What Changes

- **Module intégré `queue`** (désactivé par défaut) : file d'attente par task, commune à tous les proxies, avec passage prioritaire.
- **Proxies** : un joueur qui vise un service plein reste où il est, voit sa position et est envoyé dès qu'une place se libère, quelle que
  soit la voie (panneau, `/server`, plugin). Commande `/queue`.
- **Panneaux** : le clic sur un service plein met en file au lieu d'être refusé.

**Hors périmètre** : file à l'entrée du réseau (proxies pleins) ; file par groupe d'amis ; page du dashboard.

## Capabilities

### New Capabilities
- `player-queue` : file d'attente des services pleins.

### Modified Capabilities
- `messaging` : bucket `queue` en lecture seule.
- `connection-signs` : clic sur un service plein.

## Impact

- Nouveau module Gradle `ksmc-module-queue`, embarqué dans l'image du controller.
- `ksmc-wire`, `ksmc-bridge-common`, bridges Velocity, BungeeCord et Bukkit.
- Aucune dépendance nouvelle. Sans le module, rien ne change.
