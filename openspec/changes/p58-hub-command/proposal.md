# Proposal

## Why

Un joueur en partie n'a aucun moyen intégré de revenir au lobby : il faut un plugin tiers, qui ne connaît pas les lobbies du cloud.

## What Changes

- Commande `/hub`, alias `/lobby` et `/l`, sur Velocity, BungeeCord et Waterfall : envoie le joueur sur le meilleur lobby (règles du fallback).
- Propriétés de la task proxy `ksmc.hub.commands` (noms, vide : désactivée) et `ksmc.hub.already-message`.

## Capabilities

### Modified Capabilities
- `proxy-integration` : commande de retour au lobby.

## Impact

Bridges de proxy et documentation. Aucun changement du controller, de l'API ni des ressources.
