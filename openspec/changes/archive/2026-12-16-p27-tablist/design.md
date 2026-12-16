# Design

1. **Dans les proxies**, pas dans les serveurs : un seul endroit pour toutes les versions et tous les logiciels, moddés compris.
2. **Réglages dans un bucket signé** (comme `queue`), lus par les proxies ; le controller n'est pas sollicité pour l'affichage.
3. **Seuls les joueurs du réseau sont renommés** (registre des joueurs, relu toutes les 10 s) : les PNJ et les lignes ajoutées par d'autres
   plugins sont laissés.
4. **Textes renvoyés à chaque rafraîchissement**, même identiques : un changement de serveur ou un plugin peut les avoir effacés.

## Limites
- BungeeCord n'expose pas les lignes de la liste : pas de préfixes ni de tri.
- Minecraft n'a un ordre libre que depuis 1.21.2 ; avant, la liste reste alphabétique.
- Seuls les joueurs du même serveur sont listés : montrer tout le réseau demanderait de fausses lignes, sources de conflits.
