# Proposal

## Why

Les joueurs Bedrock n'ont qu'un proxy par task : il limite leur nombre et s'arrête à chaque mise à jour.

## What Changes

- Une task Bedrock peut avoir plusieurs proxies. Chacun reçoit son propre Service UDP et annonce son adresse aux joueurs.
- Avec `type: NodePort`, `advertiseAddresses` donne les adresses des nœuds ; avec `type: LoadBalancer`, chaque proxy a la sienne.

## Capabilities

### Modified Capabilities
- `network-exposure` : plusieurs proxies Bedrock.

## Impact

- `ksmc-api` (règle de la CRD assouplie), `ksmc-controller`. Rien ne change pour une task à un seul proxy.
