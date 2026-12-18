# Design

## Decisions

1. **Un NATS pour tout le réseau** (celui du principal) plutôt que des leaf nodes : les sujets, buckets et permissions existants
   restent identiques ; les domaines JetStream des leaf nodes auraient demandé de préfixer tous les accès KV.
2. **Vérification déléguée** : le principal ne peut pas faire de TokenReview pour un autre cluster. Il lit l'émetteur (`iss`) du
   jeton, non vérifié, pour choisir le membre, et c'est le membre qui vérifie. Un émetteur inconnu ou un membre absent : refus.
   Seuls les controllers peuvent écrire dans le bucket `clusters` et répondre sur `ksmc.<ns>.cluster.<nom>.verify`.
3. **Adresses des Pods** joignables entre clusters (VPC, ClusterMesh, Submariner) : pas de Service par serveur. Plus simple et
   sans coût de load balancer ; documenté comme prérequis.
4. **Même namespace partout et noms uniques** : le namespace fait partie des sujets ; les entrées du registre sont nommées par service.
5. **Membre sans modules** ni registre des joueurs : ils tourneraient deux fois.
6. **E2E** : deux clusters kind avec des plages de Pods distinctes et une route entre les nœuds.
