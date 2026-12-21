# Design

- Logique dans `KsmcBridge.hub` (commune), réutilise `Router.fallback` : priorité, permission, maintenance, puis le moins rempli.
- Déjà sur un lobby de priorité égale ou supérieure : le joueur reste. Depuis un lobby moins prioritaire (limbo), il est envoyé.
- Le transfert passe par la connexion normale du proxy : la file d'attente s'applique si le lobby est plein.
- Ouverte à tous, sans permission : c'est une commande de joueur, comme `/queue` et `/party`.
- `/l` est court et parfois pris (chat local) : les noms sont réglables et un nom déjà enregistré sur le proxy n'est pas remplacé.
  Une commande de proxy passe avant celle du serveur de jeu : pour garder un `/l` de serveur, le retirer de `ksmc.hub.commands`.
- Aucune dépendance nouvelle.
