# Design

## Decisions

1. **Affichage par les serveurs Bukkit**, pas par les proxies : seul le serveur sait si un autre plugin utilise déjà le tableau.
2. **S'effacer devant les autres plugins** : le tableau n'est posé que si le joueur voit le tableau commun et que rien ne s'en sert. Sinon un
   mini-jeu perdrait son affichage, ou les joueurs les couleurs de leurs équipes.
3. **Un tableau par joueur**, une équipe par ligne : le texte change sans clignoter, et la même méthode va de 1.8.8 aux versions récentes.
4. **Places du réseau** : la plus grande valeur annoncée par les proxies. Un serveur ne connaît que les siennes.

## Risks / Trade-offs

- Folia n'a pas de tableaux par joueur. Fabric et NeoForge demanderaient un code propre à chaque version : non pris en charge.
- Les versions récentes de Paper ne sont pas essayées avec un joueur en CI : les bots parlent le protocole 1.8.
