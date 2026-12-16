# Liste des joueurs du réseau (tablist)

## Why
La liste affichée par la touche Tab ne montre ni le réseau, ni le serveur, ni le rang des joueurs. Il faut aujourd'hui un plugin par proxy.

## What Changes
- Module intégré `tablist` : textes au-dessus et en dessous de la liste, préfixes et suffixes des groupes, tri par groupe.
- Affichage par les proxies Velocity (tout) et BungeeCord (textes seulement).

## Capabilities
### New Capabilities
- `tablist` : liste des joueurs du réseau.
### Modified Capabilities
- `messaging` : bucket signé `tablist`.

## Impact
Nouveau `ksmc-module-tablist`, bridges des proxies, `docs/TABLIST.md`.
