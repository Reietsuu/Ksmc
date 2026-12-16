## ADDED Requirements

### Requirement: File à l'entrée du réseau
Avec `waitingTask`, un joueur qui se connecte quand tous les lobbies accessibles sont pleins SHALL être placé sur un service de cette task et
mis en file pour le lobby, puis envoyé dès qu'une place se libère. Un lobby qui a de la place SHALL être préféré. Sans service d'attente
disponible, la connexion SHALL se faire comme sans cette option.

#### Scenario: Lobbies pleins
- **WHEN** un joueur se connecte et que tous les lobbies sont pleins
- **THEN** il arrive dans la salle d'attente et voit sa position

### Requirement: Places groupées
La file SHALL attribuer au chef d'un groupe un service qui a une place pour chaque membre, et SHALL réserver ces places le temps que les
membres arrivent.

#### Scenario: Pas assez de places ensemble
- **WHEN** le chef d'un groupe de trois attend et qu'une seule place est libre
- **THEN** il attend encore
