# Proposal

## Why

Le propriétaire veut choisir précisément le logiciel serveur de ses instances, y compris un Spigot/Paper qu'il a compilé
lui-même ou un fork maison, sans devoir l'héberger sur un site public.

## What Changes

- Résolveur `upload` : les JAR sont envoyés dans le stockage du controller (API `PUT /api/v1/software/{ns}/{name}/uploads/{version}`,
  `ksmc software upload`) ; les versions disponibles sont celles envoyées.
- Résolveur `git` : un Job de construction clone un dépôt (fork) à une ref (`{version}` remplacé), lance la commande de
  construction et garde le JAR produit. Dépôt privé : `params.secretRef` (Secret `username`/`password` du namespace).
  Mémoire du Job réglable (`params.memory`). `ksmc software rebuild` relance la construction d'une version (branche mise à jour).
- La famille (`paper`, `spigot`...) de la définition continue de choisir la configuration réseau et le bridge du fork.

## Capabilities

### Modified Capabilities
- `software-catalog` : logiciels envoyés et forks construits depuis git.

## Impact

`ksmc-controller` (résolveurs, API, BuildJobRunner), `ksmc-wrapper` (construction git), `ksmc-cli`, docs `USAGE.md`/`CLI.md`/`API.md`.
Aucune dépendance nouvelle, aucune modification des SPI figées de `ksmc-api`.
