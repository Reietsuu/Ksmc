# Design

1. **Entités normales du serveur**, pas de faux joueurs : un personnage avec un skin demande des paquets propres à chaque version de Minecraft.
   Le type est libre ; à partir de 1.21.9, `MANNEQUIN` a l'apparence d'un joueur.
2. **Jamais enregistrées dans le monde** (`setPersistent(false)`). Avant 1.13, un début de nom invisible permet de retirer les restes.
3. **Avant Minecraft 1.9**, seul le porte-armure reste immobile sans code propre à la version : il remplace le type demandé.
4. **Même module et même bucket que les panneaux** (clés `npc.*`, ignorées par les anciens bridges), mêmes règles de clic.
5. **Destination** : le service le plus rempli qui a de la place, pour que les parties démarrent.
6. **Vault en lecture seule** : Ksmc fait autorité et un serveur de jeu ne doit pas pouvoir changer les droits du réseau.
7. **Fournisseur déclaré seulement si le réseau a des groupes** : sans module `permissions`, les autres plugins gardent la main.

## Dépendance
`com.github.MilkBowl:VaultAPI:1.7.1` (JitPack), à la compilation seulement : c'est l'interface que les plugins attendent. Rien n'est embarqué.
