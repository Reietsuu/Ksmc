# Design

## Decisions

1. **Une clé par proxy, créée en mémoire à son démarrage**, et non la clé du controller : un proxy compromis ne peut pas signer un événement
   cloud ni une permission.
2. **Publication de la clé** : le proxy l'envoie dans son rapport d'état, dont NATS garantit l'émetteur ; le controller la recopie dans
   `ServiceInfo`, signé. Aucun nouvel échange.
3. **Même forme que le bucket `services`** : le JSON garde ses champs et reçoit `signer` et `signed`. Un ancien proxy lit toujours l'entrée.
4. **Suppression** : une entrée signée vide, qui expire avec le bucket (30 s). Un ancien proxy y voit une session libre.
5. **Rejeu** : refusé si la signature a plus de 2 min d'écart avec l'arrivée dans NATS, ou si le même proxy a signé depuis une entrée plus
   récente pour ce joueur. Les dates de deux proxies ne sont jamais comparées : leurs horloges peuvent différer.
6. **Les clés connues restent en mémoire** quand le registre des services expire : une panne du controller ne vide pas la liste des joueurs.
7. **Entrée fausse à la place d'une vraie** : elle compte comme absente et peut être remplacée ; elle ne bloque pas la connexion.

## Risks / Trade-offs

- **Mise à jour** : les entrées d'un proxy sans clé sont acceptées telles quelles. La protection est complète une fois tous les proxies
  redémarrés.
- **Horloges** : plus de 2 min d'écart entre un proxy et NATS font ignorer ses joueurs ; un avertissement le signale.
- **Rejeu restant** : la dernière entrée d'un proxy peut être recopiée dans les 2 min qui suivent la reprise de la session par un autre.
- **Déni de service** : une entrée écrasée revient au rafraîchissement suivant (10 s).
