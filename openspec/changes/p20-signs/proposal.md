# Proposal

## Why

Dans un lobby, les joueurs choisissent leur partie sur des panneaux qui montrent les services ouverts. Les services naissent et
meurent en continu : des panneaux fixes ou un plugin à configurer sur chaque copie du lobby ne suivent pas. CloudNet fournit un
module de panneaux ; Ksmc n'en a pas.

## What Changes

- **Module intégré `signs`** (désactivé par défaut) : liste des panneaux et textes, gérés par commande en jeu, API REST, CLI et page
  du dashboard.
- **Bridge Spigot/Paper/Folia** : chaque panneau affiche un service de la task visée (joueurs, état) et y envoie le joueur au clic.
- **Un panneau vaut pour toute la task** : posé sur `lobby-1`, il apparaît sur toutes les copies du lobby.
- La diffusion signée du module `permissions` devient un outil commun aux modules (`ModuleContext.mirror`).

**Hors périmètre** : PNJ ; Fabric et NeoForge ; blocs colorés derrière les panneaux ; file d'attente pour les services pleins.

## Capabilities

### New Capabilities
- `connection-signs` : gestion, affichage et clic des panneaux de connexion.

### Modified Capabilities
- `messaging` : bucket `signs`, en lecture seule pour les services.
- `module-system` : copie signée d'un jeu d'entrées vers les services.

## Impact

- Nouveau module Gradle `ksmc-module-signs`, embarqué dans l'image du controller.
- `ksmc-wire` (modèle, attribution et rendu, Java 8), `ksmc-bridge-common`, `ksmc-bridge-bukkit` (commande `/cloudsign`), `ksmc-api`.
- Aucune dépendance nouvelle. Sans le module, rien ne change sur les serveurs.
