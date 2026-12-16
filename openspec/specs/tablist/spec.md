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
