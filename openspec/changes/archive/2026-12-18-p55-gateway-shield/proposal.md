# Proposal

## Why

Sur la machine du propriétaire (k3s), le répartiteur derrière servicelb perdait l'adresse des joueurs : il a fallu un relais haproxy
à la main. Le propriétaire demande que le répartiteur pose lui-même les réglages nécessaires, et qu'un anti-DDoS comme TCPShield
puisse être activé ou non.

## What Changes

- `expose.gateway.hostPort` : le répartiteur écoute directement sur le port des nœuds (adresse des joueurs conservée, sans load
  balancer) ; un répartiteur par nœud, Service de la task en ClusterIP.
- `expose.gateway.shield` (`provider: tcpshield`, `cidrs`) : seules les adresses de l'anti-DDoS sont acceptées, leur en-tête PROXY
  protocol est lu. Liste TCPShield intégrée et relue toutes les heures.

## Capabilities

### Modified Capabilities
- `network-exposure` : répartiteur sur le port des nœuds, anti-DDoS.

## Impact

- `ServiceTaskSpec.Gateway` (deux champs facultatifs, API figée : ajout), CRD, `Gateway`, `GatewayShield`, `GatewayDeployment`,
  `ProxyExposure`, docs, e2e `MultiProxyE2eTest`. Aucune dépendance nouvelle. Sans ces champs : rien ne change.
