# Proposal

## Why

Un réseau qui vient de CloudNet doit ressaisir ses groupes et ses joueurs à la main.

## What Changes

- Import des permissions de CloudNet 3 et 4 par la CLI, l'API et le dashboard, avec aperçu : groupes (`permissions.json`) et joueurs (export
  de la table `cloudnet_permission_users`).

## Capabilities

### Modified Capabilities
- `player-permissions` : import CloudPerms.

## Impact

- `ksmc-module-permissions` seulement. Aucune dépendance nouvelle.
