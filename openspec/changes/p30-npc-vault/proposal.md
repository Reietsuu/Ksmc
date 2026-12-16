# PNJ de connexion et compatibilité Vault

## Why
Beaucoup de lobbies utilisent des personnages plutôt que des panneaux. Et les plugins qui lisent les groupes et préfixes par Vault (chat,
économie, tableau des scores) ne voient pas ceux du réseau.

## What Changes
- Module `signs` : PNJ placés en jeu (`/cloudnpc`), par l'API, la CLI, et listés dans le dashboard.
- Bridge Bukkit : fournisseur Vault (groupes, préfixes, suffixes, permissions), en lecture seule.

## Capabilities
### Modified Capabilities
- `connection-signs` : PNJ.
- `player-permissions` : Vault.

## Impact
Module `signs`, bridge Bukkit, `docs/SIGNS.md`, `docs/PERMISSIONS.md`. Dépendance de compilation : VaultAPI.
