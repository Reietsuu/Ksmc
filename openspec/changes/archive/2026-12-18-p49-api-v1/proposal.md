# Proposal

## Why

La v1.0.0 fige ce qui existe. Les ressources Kubernetes doivent passer en `ksmc.io/v1` sans casser les manifestes ni les objets existants.

## What Changes

- Les CRDs servent `v1` (version stockée) et `v1alpha1` (même schéma, dépréciée, avertissement à chaque usage).
- Controller, CLI, dashboard, chart, exemples et docs utilisent `ksmc.io/v1`.

## Capabilities

### Modified Capabilities
- `resource-model` : version `v1`.

## Impact

- `ksmc-api` (version, génération des CRDs), chart, dashboard, docs, exemples, tests. Aucun champ ne change.
