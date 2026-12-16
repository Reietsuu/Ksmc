# Design

1. **Pods simulés, le reste est réel** : kwok annonce les Pods prêts sans rien lancer ; chaque service a un vrai `KsmcBridge`, connecté avec
   le jeton de son Pod. Controller, NATS et API Kubernetes sont les vrais. Non mesuré : Minecraft, les proxies eux-mêmes, le réseau.
2. **Hors CI** : les durées dépendent de la machine, et une machine GitHub partagée donnerait de faux échecs.
3. **Joueurs du réseau** : chaque connexion relisait tout le bucket `players`, une requête par joueur en ligne. Les proxies en gardent une copie
   tenue à jour par surveillance. NATS n'annonce pas l'expiration d'une entrée : la copie l'applique elle-même après 30 s. Le verrou de
   session reste lu dans NATS, seule la recherche d'un même pseudo sous un autre UUID passe par la copie.
4. **Rapports des services** : traités un par un par le controller, ils prenaient du retard. Ils le sont maintenant en parallèle, un à la fois par
   service ; seul le dernier rapport en attente compte, sauf un gel signalé, qui n'est jamais perdu.
5. **Liste des joueurs (API)** : lecture du bucket en un passage au lieu d'une requête par joueur.
