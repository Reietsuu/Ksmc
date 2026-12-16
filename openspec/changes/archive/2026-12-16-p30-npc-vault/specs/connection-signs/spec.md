## ADDED Requirements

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
