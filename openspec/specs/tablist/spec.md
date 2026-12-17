# tablist Specification

## Purpose
Afficher sur tout le réseau une liste des joueurs commune : textes d'en-tête et de pied, préfixes et ordre des groupes.

## Requirements

### Requirement: Textes de la liste des joueurs
Le module `tablist` SHALL faire afficher par les proxies des textes au-dessus et en dessous de la liste des joueurs, avec des repères
remplacés pour chaque joueur (réseau, serveur, latence, groupe). Un changement de réglage SHALL s'appliquer sans redémarrage. Sans le module,
les proxies SHALL NOT modifier la liste.

#### Scenario: Changement de serveur
- **WHEN** un joueur change de serveur
- **THEN** le texte montre son nouveau serveur

#### Scenario: Module désactivé
- **WHEN** le module est désactivé
- **THEN** les textes et les noms ajoutés sont retirés

### Requirement: Noms et ordre dans la liste
Sur Velocity, le module SHALL afficher les joueurs du réseau avec le préfixe et le suffixe de leur groupe et placer les groupes de plus haute
priorité en premier si le client le permet. Les lignes qui ne sont pas des joueurs du réseau SHALL rester inchangées.

#### Scenario: Changement de groupe
- **WHEN** un joueur reçoit un groupe qui a un préfixe
- **THEN** les autres joueurs voient ce préfixe dans la liste sans se reconnecter

### Requirement: Joueurs des autres serveurs
Quand `otherServersFormat` est réglé, le module `tablist` SHALL ajouter sur Velocity les joueurs des autres serveurs du réseau, quel que soit
leur proxy, dans la limite de 80 lignes et en commençant par les groupes de plus haute priorité. Un joueur qui a la permission
`ksmc.tablist.hidden`, donnée telle quelle, SHALL NOT être ajouté. Sans ce réglage, la liste SHALL rester celle du serveur.

#### Scenario: Joueur d'un autre proxy
- **WHEN** Alice et Bob sont sur deux serveurs et deux proxies différents
- **THEN** Alice voit Bob et son serveur dans la liste

#### Scenario: Les joueurs se rejoignent
- **WHEN** Bob rejoint le serveur d'Alice
- **THEN** la ligne ajoutée est retirée, et celle du serveur reste

#### Scenario: Joueur caché
- **WHEN** Bob a la permission `ksmc.tablist.hidden`
- **THEN** il n'apparaît pas dans la liste des autres serveurs

### Requirement: Tableau des scores
Quand `sidebar` est réglé, les serveurs Bukkit des tasks choisies SHALL afficher à chaque joueur un tableau des scores dont les repères sont
remplacés et rafraîchis. Ils SHALL NOT remplacer le tableau d'un autre plugin ni masquer les équipes du tableau commun. Un changement de
réglage SHALL s'appliquer sans redémarrage.

#### Scenario: Changement de serveur
- **WHEN** un joueur change de serveur
- **THEN** le tableau montre son nouveau serveur

#### Scenario: Mini-jeu avec son propre tableau
- **WHEN** un plugin donne son tableau à un joueur
- **THEN** le joueur garde celui du plugin

#### Scenario: Task non choisie
- **WHEN** `sidebarTasks` ne contient pas la task du serveur
- **THEN** aucun tableau n'est affiché
