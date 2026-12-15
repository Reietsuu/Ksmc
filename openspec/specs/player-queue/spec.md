# player-queue Specification

## Purpose
Faire patienter équitablement les joueurs qui visent un service plein et les y envoyer dès qu'une place se libère.

## Requirements

### Requirement: Mise en file
Un joueur en jeu qui vise un service plein, ou une task qui a déjà une file, SHALL être mis en file pour cette task et SHALL rester sur son
serveur. La connexion au réseau et les services `fallback` SHALL ne jamais être mis en file.

#### Scenario: Service plein
- **WHEN** un joueur du lobby vise un service plein
- **THEN** il reste au lobby et voit sa position

#### Scenario: Place libérée pendant l'attente des autres
- **WHEN** une place se libère alors que des joueurs attendent
- **THEN** un nouveau venu passe derrière eux

### Requirement: Ordre et envoi
La file SHALL être commune à tous les proxies, les joueurs prioritaires d'abord, puis par ancienneté. Le premier SHALL être envoyé dès
qu'un service de la task a une place, sans accorder une même place deux fois.

#### Scenario: Deux proxies
- **WHEN** deux joueurs attendent sur deux proxies et qu'une place se libère
- **THEN** seul le plus ancien est envoyé

### Requirement: Continuité
La file SHALL survivre au redémarrage du controller. Si le module ne répond plus, un joueur en attente SHALL pouvoir rejoindre un service
qui a de la place.

#### Scenario: Bascule du controller
- **WHEN** le controller est remplacé pendant une attente
- **THEN** les joueurs gardent leur ordre

### Requirement: Sortie de la file
Un joueur SHALL pouvoir quitter la file par `/queue leave` ; il SHALL en sortir à sa déconnexion et à son arrivée.

#### Scenario: Abandon
- **WHEN** un joueur lance `/queue leave`
- **THEN** il n'est pas envoyé et les suivants avancent
