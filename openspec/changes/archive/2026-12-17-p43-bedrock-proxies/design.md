# Design

## Decisions

1. **Annonce commune, jeu par proxy** : NetherNet commence en TCP, puis le joueur joint en UDP les adresses que le proxy lui donne
   (`advertise-addresses` de Geyser). Le proxy qui répond en TCP donne l'adresse de son propre Service UDP : les deux connexions arrivent
   au même proxy, sans affinité de session (Kubernetes la tient séparément pour chaque port et chaque protocole).
2. **Service UDP par proxy**, possédé par le CloudService : il disparaît avec le proxy.
3. **NodePort** : port choisi par Kubernetes, différent pour chaque proxy ; les adresses des nœuds viennent de `advertiseAddresses`.
   **LoadBalancer** : une adresse par proxy, attendue avant le démarrage (le wrapper redemande son manifeste).
4. **Une task à un seul proxy garde le fonctionnement actuel**, UDP compris sur le Service de la task.

## Risks / Trade-offs

- En NodePort, le pare-feu doit laisser passer en UDP toute la plage des NodePort.
- En LoadBalancer, une adresse publique par proxy peut coûter chez un hébergeur.
- Pas essayé avec un vrai client Bedrock : la CI vérifie les Services et l'adresse annoncée par chaque Geyser.
