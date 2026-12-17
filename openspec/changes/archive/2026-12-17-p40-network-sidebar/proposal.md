# Proposal

## Why

Un réseau affiche souvent un tableau à droite de l'écran (serveur, joueurs en ligne, adresse). Il faut aujourd'hui un plugin à régler sur
chaque serveur, qui ne connaît pas le réseau.

## What Changes

- Réglages `sidebar`, `sidebarTitle` et `sidebarTasks` du module `tablist`. Aucun tableau par défaut.

## Capabilities

### Modified Capabilities
- `tablist` : tableau des scores.

## Impact

- `ksmc-wire`, `ksmc-module-tablist`, `ksmc-bridge-common`, `ksmc-bridge-bukkit`. Serveurs à redémarrer une fois.
