# Design

## Decisions

1. **Affichage par Velocity**, comme le reste du module : rien à installer sur les serveurs. BungeeCord n'a pas d'API pour ajouter des lignes.
2. **UUID dérivé** (version 12, inutilisée) pour les lignes ajoutées. Avec le vrai UUID, la ligne se confondrait avec celle du serveur quand
   deux joueurs s'y rejoignent, et la retirer rendrait le joueur invisible en jeu.
3. **80 lignes au plus**, la limite de Minecraft : le coût par joueur ne dépend pas de la taille du réseau.
4. **Skin** repris pour les joueurs du même proxy seulement : le publier dans le registre coûterait environ 1,5 Ko par joueur toutes les 10 s.
5. **Joueurs cachés par une permission donnée telle quelle** : `*` ne compte pas, sinon les administrateurs disparaîtraient tous.

## Risks / Trade-offs

- Un joueur caché par un plugin de vanish reste visible des autres serveurs sans cette permission. D'où l'option désactivée par défaut.
- Un changement de serveur apparaît après une période de rafraîchissement ; le joueur peut être en double pendant ce temps.
- Les noms des autres serveurs peuvent être proposés par la complétion du chat.
