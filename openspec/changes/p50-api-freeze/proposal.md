# Proposal

## Why

La v1.0.0 promet de ne plus casser les intégrations (modules, plugins, scripts sur l'API REST). Une promesse sans vérification se perd
à la première PR.

## What Changes

- Signatures publiques de `ksmc-api`, `ksmc-wire` et `ksmc-plugin-api` commitées dans `api/*.api`, vérifiées par `check` (`apiCheck`).
- Opérations de l'API REST figées dans `api/rest-v1.txt`, vérifiées par un test.
- `docs/COMPATIBILITY.md` : ce qui est figé, comment ajouter, comment déprécier.

## Capabilities

### Modified Capabilities
- `rest-api` : opérations figées.

## Impact

- Nouveau projet de build non publié `ksmc-apicheck`, convention `ksmc.api-signatures`, docs. Aucun changement de comportement.
