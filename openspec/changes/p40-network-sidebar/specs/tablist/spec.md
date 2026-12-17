## ADDED Requirements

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
