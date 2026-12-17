# Design

## Decisions

1. **Répartiteur maison** plutôt que HAProxy ou Envoy : il lit directement l'état des CloudServices (joueurs, arrêt voulu) sans
   générer de configuration ni recharger ; pas d'image supplémentaire à maintenir (image du controller, threads virtuels Java 21).
2. **Moins rempli** = `status.onlinePlayers` + connexions en cours ouvertes par ce répartiteur, pour répartir une rafale avant que les
   compteurs de joueurs se mettent à jour. Plusieurs répartiteurs ne se coordonnent pas : l'écart reste faible.
3. **PROXY protocol v2 toujours** vers les proxies (sinon toutes les IP seraient celle du répartiteur) ; Ksmc l'active sur Velocity et
   BungeeCord quand `gateway` est posé. Entrant : v1 et v2 acceptés si `expose.proxyProtocol`.
4. **Pas de sondage du proxy** : l'état `Running` vient déjà des sondes du Pod ; une connexion refusée par un proxy est fermée et le
   client réessaie.
5. **Bedrock exclu** : UDP sans connexion, Geyser annonce déjà une adresse par proxy (p43).
6. Le Deployment appartient à la task (ownerReference) et disparaît quand `gateway` est retiré.
