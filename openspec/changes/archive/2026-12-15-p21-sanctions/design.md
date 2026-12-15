# Design

## Context

Les proxies sont le seul passage obligé des joueurs ; les serveurs sont jetables. Les entrées signées (`SignedMirror`) diffusent déjà
permissions et panneaux. Un channel ne prouve pas son émetteur : insuffisant pour bannir.

## Decisions

1. **Autorité et historique** : le module garde tout dans `sanctions.jsonl` (une ligne par création ou levée, la dernière version d'un
   identifiant fait foi, compacté au démarrage). Un ajout en fin de fichier coûte le même prix avec dix ou cent mille sanctions.
   Une dernière ligne coupée par un arrêt brutal est ignorée.
2. **Diffusion minimale** : le bucket signé `sanctions` ne contient que les sanctions actives (identifiant, motif, fin), clé
   `ban.<uuid>` ou `mute.<uuid>`. L'auteur et l'historique n'en sortent pas, car tous les services lisent ce bucket.
3. **Une seule sanction active par type et par joueur** : une nouvelle remplace la précédente, qui reste dans l'historique.
4. **Application** : chaque proxy refuse la connexion et expulse à la réception du bannissement ; l'expiration est évaluée sur place,
   donc juste même si le controller est arrêté. Avant le premier chargement, un proxy laisse entrer, puis expulse : le réseau ne se
   ferme pas parce que le cloud est injoignable.
5. **Mute sur les serveurs, pas sur les proxies** : depuis Minecraft 1.19.1, bloquer un message signé sur un proxy déconnecte le joueur.
   Spigot/Paper/Folia : chat et commandes de `mutedCommands` ; NeoForge : de même ; Fabric : chat, `/me` et `/say` seulement, faute
   d'événement de commande.
6. **Demandes prouvées** : sujet `ksmc.<ns>.mreq.<module>.<service>`, que NATS n'autorise qu'à ce service. Un en-tête distingue une
   demande d'une réponse que le service aurait fait publier par un autre, et les relais JetStream sont écartés (`Origin`). Le
   controller donne au module la task et l'environnement du service lus dans Kubernetes. Le module n'accepte que les proxies : un
   serveur de jeu compromis ne peut pas sanctionner. Un proxy compromis le peut, mais il contrôle déjà les connexions.
7. **Commandes** : enregistrées seulement quand le module est actif (entrée `settings` présente), pour ne pas masquer les `/ban` et
   `/unban` des serveurs. `commands: false` les retire. Permissions `ksmc.command.<nom>`, vérifiées par le proxy.
   Aussi `/ksmc ban …` sur Velocity.
8. **Désigner un joueur** : UUID, nom d'un joueur vu depuis le démarrage du controller, ou nom déjà sanctionné. `KnownPlayers`, extrait
   du module `permissions`, sert aux deux.
9. **Dashboard** : l'expulsion sans bannissement existe déjà sur la page Joueurs ; le module ne la double pas.

## Risks / Trade-offs

- En mode hors ligne (`online-mode=false`), un joueur banni revient avec un autre nom : la sanction vise l'UUID.
- Un modérateur peut sanctionner un administrateur : pas de hiérarchie dans cette version.
