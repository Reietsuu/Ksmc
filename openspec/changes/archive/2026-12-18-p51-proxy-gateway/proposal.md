# Proposal

## Why

Le Service Kubernetes d'une task proxy répartit les connexions sans tenir compte du remplissage des proxies, et peut encore envoyer un
joueur vers un proxy qui s'arrête (le temps que le Pod quitte les endpoints). Le propriétaire demande un load balancer pour les proxies.

## What Changes

- `expose.gateway` sur une task proxy : Deployment de répartiteurs (image du controller, commande `gateway`), sans état.
- Chaque connexion va au proxy `Running`, voulu `Running` et non supprimé qui a le moins de joueurs (plus les connexions ouvertes par ce
  répartiteur) ; adresse du joueur en PROXY protocol v2, activé sur les proxies ; PROXY protocol entrant lu si `expose.proxyProtocol`.
- Le Service de la task mène au répartiteur. Refusé avec `expose.bedrock` (UDP).
- Chart : compte `ksmc-gateway` (lecture des CloudServices), droits `deployments` du controller, `KSMC_CONTROLLER_IMAGE`.

## Capabilities

### Modified Capabilities
- `network-exposure` : répartiteur Ksmc.

## Impact

- `ksmc-api` (champ ajouté, compatible), controller, chart, docs. Aucune dépendance nouvelle.
