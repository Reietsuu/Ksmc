# Purpur, Pufferfish et joueurs Bedrock

## Why
Purpur et Pufferfish sont courants et demandaient d'écrire une définition à la main. Les joueurs Minecraft Bedrock (téléphone, console)
ne pouvaient pas rejoindre le réseau sans installer et exposer Geyser soi-même.

## What Changes
- Définitions `purpur` et `pufferfish` ; résolveur `purpur` ; le résolveur `jenkins` accepte un job par version de Minecraft.
- `expose.bedrock` sur une task proxy : Geyser et Floodgate installés, port ouvert en TCP et en UDP.

## Capabilities
### Modified Capabilities
- `software-catalog` : nouveaux logiciels.
- `network-exposure` : joueurs Bedrock.

## Impact
CRD `ServiceTask`, chart, controller, `docs/USAGE.md`.
