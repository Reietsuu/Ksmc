# Proposal

## Why

CloudNet propose Sponge ; Ksmc ne l'a pas. Des réseaux qui migrent ont des serveurs Sponge.

## What Changes

- Résolveur `sponge` (API de téléchargement de SpongePowered) et définition `sponge` (SpongeVanilla) installée par le chart.
- Famille `sponge` : le wrapper règle le forwarding des proxies dans la config de Sponge.

## Capabilities

### Modified Capabilities
- `software-catalog` : douze logiciels par défaut.

## Impact

- `ksmc-api` (famille `sponge` dans la CRD), `ksmc-controller`, `ksmc-wrapper`, chart. Pas de bridge Sponge : le service est suivi par le ping du wrapper.
