# Proposal

## Why

La liste des joueurs (Tab) ne montre que ceux du même serveur. Sur un réseau, on veut voir ses amis et l'équipe où qu'ils soient.

## What Changes

- Réglage `otherServersFormat` du module `tablist` : ajoute les joueurs des autres serveurs, avec leur serveur. Désactivé par défaut.
- Permission `ksmc.tablist.hidden` pour ne pas être montré aux autres serveurs.

## Capabilities

### Modified Capabilities
- `tablist` : joueurs des autres serveurs.

## Impact

- `ksmc-wire`, `ksmc-module-tablist`, `ksmc-bridge-common`, `ksmc-bridge-velocity`. Proxies à redémarrer une fois.
