# connection-signs Specification

## Purpose
Afficher les services ouverts sur des panneaux du lobby et y envoyer les joueurs qui cliquent.

## Requirements

### Requirement: Panneaux d'une task
Le module `signs` SHALL conserver des panneaux définis par la task où ils se trouvent, leur monde, leur position et la task visée.
Un panneau SHALL être actif sur tous les services de sa task, présents et futurs, sans redémarrage.

#### Scenario: Nouvelle copie du lobby
- **WHEN** un panneau est créé sur `lobby-1` et que `lobby-2` démarre ensuite
- **THEN** le panneau est actif sur `lobby-2`

### Requirement: Affichage en direct
Chaque panneau SHALL montrer un service différent de la task visée, avec ses joueurs et son état, et SHALL le garder tant qu'il est
proposé. Le service courant, les services préparés et ceux dont l'état est masqué SHALL NOT être proposés. Sans service à montrer, le
panneau SHALL l'indiquer.

#### Scenario: Partie commencée
- **WHEN** un service passe à l'état `INGAME`
- **THEN** son panneau montre un autre service, ou qu'il en cherche un

#### Scenario: Plus de panneaux que de services
- **WHEN** trois panneaux visent une task qui a deux services
- **THEN** deux panneaux montrent chacun un service et le troisième qu'il en cherche un

### Requirement: Connexion au clic
Un clic sur un panneau SHALL envoyer le joueur vers le service affiché. Un service en démarrage ou en maintenance SHALL être refusé avec
un message, sauf contournement de la maintenance. Un service plein SHALL mettre le joueur en file si la file d'attente est active, et
SHALL être refusé sinon.

#### Scenario: Clic sur un service ouvert
- **WHEN** un joueur clique sur le panneau de `bedwars-2`
- **THEN** il est transféré sur `bedwars-2`

#### Scenario: Clic sur un service plein
- **WHEN** la file d'attente est active et qu'un joueur clique sur le panneau d'un service plein
- **THEN** il est mis en file pour la task de ce service

### Requirement: Gestion contrôlée
La création et la suppression SHALL être possibles en jeu avec `ksmc.command.sign`, et par l'API REST, la CLI et le dashboard avec
`signs.write` ; la lecture SHALL exiger `signs.read`. La création en jeu SHALL pouvoir être désactivée.

#### Scenario: Joueur sans permission
- **WHEN** un joueur sans `ksmc.command.sign` lance `/cloudsign create bedwars`
- **THEN** la commande est refusée

#### Scenario: Panneau protégé
- **WHEN** un joueur tente de casser un panneau de connexion
- **THEN** le bloc reste en place

### Requirement: Textes configurables
Les quatre lignes de chaque situation SHALL être configurables dans la configuration du module et appliquées sans redémarrage.

#### Scenario: Texte modifié
- **WHEN** un administrateur change le texte `online`
- **THEN** les panneaux affichent le nouveau texte en quelques secondes

### Requirement: PNJ de connexion
Un administrateur SHALL pouvoir placer un PNJ qui envoie vers une task, sur tous les serveurs de la task où il se trouve. Le PNJ SHALL rester
immobile et invulnérable, SHALL montrer le nombre de joueurs, et un clic SHALL envoyer le joueur vers un service qui a de la place. Il SHALL
réapparaître s'il est supprimé du monde.

#### Scenario: Clic
- **WHEN** un joueur clique sur un PNJ
- **THEN** il est envoyé sur le service le plus rempli qui a encore de la place

#### Scenario: Aucun service
- **WHEN** aucun service de la task n'est disponible
- **THEN** le joueur en est averti et reste sur son serveur

### Requirement: Bloc coloré selon la situation
Quand `blocks` donne une couleur à la situation d'un panneau, le bloc qui le porte SHALL prendre cette couleur en gardant sa matière, s'il est
déjà teint. Tout autre bloc SHALL rester inchangé.

#### Scenario: Service ouvert
- **WHEN** un panneau posé sur de la laine blanche montre un service ouvert et que `blocks.online` vaut `lime`
- **THEN** la laine devient vert clair et le panneau reste en place

#### Scenario: Décor
- **WHEN** le panneau est posé sur de la pierre
- **THEN** la pierre ne change pas

### Requirement: Skin des PNJ
Un PNJ `mannequin` SHALL pouvoir prendre l'apparence d'un joueur désigné par son pseudo, sur les serveurs qui le permettent. Le skin SHALL être
refusé pour un autre type de PNJ.

#### Scenario: Création avec un skin
- **WHEN** un administrateur crée un PNJ `mannequin` avec le pseudo `Notch`
- **THEN** les serveurs de la task montrent un mannequin qui porte ce profil
