# Proposal

## Why

Les permissions des joueurs se règlent aujourd'hui serveur par serveur. Sur un réseau où les services naissent et meurent en
continu, il faut un plugin tiers et une base de données pour que « modérateur » veuille dire la même chose partout. CloudNet
fournit CloudPerms ; Ksmc n'a pas d'équivalent.

## What Changes

- **Module intégré `permissions`** (désactivé par défaut) : groupes et joueurs, gérés par l'API REST, la CLI et une page du
  dashboard.
- **Application immédiate par les bridges** sur Velocity, BungeeCord/Waterfall et Spigot/Paper/Folia, sans plugin à installer.
- **Règles** : héritage et priorité des groupes, jokers, refus explicites, durée limitée, portée à une task.
- **API des plugins 1.2.0** : lire les groupes, le préfixe et les permissions d'un joueur.

**Hors périmètre** : Fabric et NeoForge (pas de système de permissions commun) ; pont Vault ; commandes en jeu ; import
depuis LuckPerms ou CloudPerms ; mise en forme du chat (les préfixes sont fournis, pas affichés).

## Capabilities

### New Capabilities
- `player-permissions` : modèle, résolution, administration et application des permissions des joueurs.

### Modified Capabilities
- `plugin-api` : lecture des permissions.
- `messaging` : bucket `permissions`, en lecture seule pour les services.

## Impact

- Nouveau module Gradle `ksmc-module-permissions`, embarqué dans l'image du controller (`/opt/ksmc/modules/permissions.jar`).
- `ksmc-wire` (modèle et résolution, Java 8), bridges, `ksmc-plugin-api`, `ServicePermissions`.
- Aucune dépendance nouvelle. Sans le module, rien ne change sur les serveurs.
