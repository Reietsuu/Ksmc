# Proposal

## Why

La CI ne teste que la mise à jour depuis la version précédente. Un cluster resté sur une version plus ancienne ne sait pas s'il peut passer
directement à la dernière, ni ce qu'il doit faire avant.

## What Changes

- La mise à jour est testée depuis la dernière version corrective de chaque version mineure, v0.1 comprise.
- Le test vérifie aussi ce qui n'était pas contrôlé : comptes, données du controller, retour d'un service qui tourne.
- `docs/INSTALL.md` donne la liste des versions de départ prises en charge et les étapes propres à chacune.

**Hors périmètre** : le retour à une version antérieure.

## Capabilities

### Modified Capabilities
- `deployment` : versions de départ prises en charge pour une mise à jour.

## Impact

- `scripts/e2e-upgrade.sh`, un workflow GitHub Actions, documentation. Aucun changement du code, sauf si un essai révèle un défaut.
