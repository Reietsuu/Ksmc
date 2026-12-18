# Proposal

## Why

Le propriétaire demande qu'un réseau puisse s'étendre sur plusieurs clusters Kubernetes (autre région, plus de capacité).

## What Changes

- `cluster.name` et `cluster.role` (`primary` | `member`) dans le chart.
- Un membre utilise le NATS du principal ; son controller s'annonce (bucket `clusters`, émetteur de ses jetons) et vérifie, à la
  demande du principal, les jetons de ses Pods. Le principal, seul à répondre à l'auth callout, lui confie ceux qu'il ne reconnaît pas.
- Chaque controller ne traite que les rapports de ses propres services ; le registre des joueurs et les modules restent au principal.

## Capabilities

### Modified Capabilities
- `high-availability` : réseau sur plusieurs clusters.

## Impact

- Controller (`cluster/`, auth callout, mode membre), chart, `docs/MULTICLUSTER.md`, essai `scripts/e2e-multicluster.sh` (job CI).
  Aucune dépendance nouvelle. Sans `cluster.name` : rien ne change.
