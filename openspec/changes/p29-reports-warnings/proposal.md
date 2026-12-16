# Signalements, avertissements et hiérarchie

## Why
Les joueurs ne peuvent pas prévenir l'équipe, les modérateurs n'ont rien entre « ne rien faire » et « mute », et n'importe quel modérateur peut
bannir un administrateur.

## What Changes
- `/report` pour les joueurs ; annonce à l'équipe, `/reports`, dashboard et CLI pour les traiter.
- `/warn` et `/unwarn` ; sanction automatique réglable au énième avertissement.
- En jeu, un modérateur ne peut pas sanctionner un membre de l'équipe de rang égal ou supérieur.

## Capabilities
### Modified Capabilities
- `player-sanctions` : avertissements, signalements, hiérarchie.

## Impact
Module `sanctions`, bridges des proxies, `docs/SANCTIONS.md`. Nouvelles permissions `ksmc.command.warn`, `unwarn`, `reports`,
`ksmc.reports.notify`.
