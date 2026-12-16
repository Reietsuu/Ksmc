# Essais de charge

## Why
Le comportement de Ksmc avec des centaines de services et des milliers de joueurs n'a jamais été mesuré.

## What Changes
- `scripts/load-kind.sh` : essai de charge reproductible sur une seule machine.
- Corrections des deux limites trouvées : connexion des joueurs et suivi de l'état des serveurs.

## Capabilities
### Modified Capabilities
- `server-bridge` : tenue en charge.
- `delivery-pipeline` : essai de charge.

## Impact
`ksmc-bridge-common`, `ksmc-messaging-nats`, `ksmc-controller`, `ksmc-e2e`, `docs/PERFORMANCE.md`.
