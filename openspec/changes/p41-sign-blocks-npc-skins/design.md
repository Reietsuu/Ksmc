# Design

## Decisions

1. **Seul un bloc déjà teint change, et il garde sa matière** : un mauvais réglage ne peut pas abîmer le décor, et l'auteur du lobby choisit
   les blocs concernés en les posant.
2. **Vrai bloc**, et non une illusion envoyée à chaque joueur : rien à renvoyer à chaque chargement de chunk.
3. **Skin par pseudo, avec le mannequin de Minecraft** : aucun paquet réseau propre à une version. L'API est appelée par réflexion, le
   bridge étant compilé pour 1.8.8.

## Risks / Trade-offs

- Les serveurs d'avant Paper 1.21.9 n'ont pas de skin ; un avertissement le signale.
- Le rendu du skin dépend de Mojang et ne se vérifie qu'avec un vrai client ; la CI vérifie que le serveur a bien le profil demandé.
