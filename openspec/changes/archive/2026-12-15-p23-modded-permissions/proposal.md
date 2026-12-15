# Proposal

## Why

Le module `permissions` ne couvre ni Fabric ni NeoForge : un grade donné sur le réseau n'y a aucun effet. Et qui vient de LuckPerms
doit ressaisir à la main tous ses groupes et joueurs.

## What Changes

- **Fabric** : réponses du réseau aux deux API que les mods utilisent (`fabric-permission-api-v1`, officielle, et
  `fabric-permissions-api-v0`, de LuckPerms).
- **NeoForge** : gestionnaire de permissions `ksmc:network`, choisi d'office si le serveur n'en a pas configuré un autre.
- **Commandes de base** (`/kick`, `/gamemode`…) : permission `minecraft.command.<nom>`, comme sur Spigot et Paper.
- **Import LuckPerms** : groupes et joueurs d'un fichier `/lp export`, avec un compte rendu de ce qui n'a pas d'équivalent.

**Hors périmètre** : pont Vault ; import CloudPerms ; sélecteurs (`@a`) et sous-commandes réservées aux opérateurs.

## Capabilities

### New Capabilities
Aucune.

### Modified Capabilities
- `player-permissions` : serveurs Fabric et NeoForge, commandes de base, import LuckPerms.
- `module-system` : argument fichier des commandes CLI, corps de requête plus gros.

## Impact

- `ksmc-bridge-fabric`, `ksmc-bridge-neoforge`, code partagé `ksmc-bridge-vanilla`, `ksmc-module-permissions`.
- Dépendance de compilation seulement : `me.lucko:fabric-permissions-api` (voir design). Sans le module, rien ne change.
