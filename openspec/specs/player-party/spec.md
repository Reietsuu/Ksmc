# player-party Specification

## Purpose
Permettre aux joueurs de former un groupe d'amis qui change de serveur ensemble, même répartis sur plusieurs proxies.

## Requirements

### Requirement: Gestion d'un groupe
Les joueurs SHALL pouvoir former un groupe par invitation, sur tout le réseau, avec `/party`. Seul le chef SHALL pouvoir inviter et retirer un
membre. Si le chef part, le plus ancien membre SHALL le remplacer ; un groupe d'un seul joueur SHALL être dissous.

#### Scenario: Invitation entre proxies
- **WHEN** un joueur invite un joueur connecté à un autre proxy et qu'il accepte
- **THEN** les deux sont dans le même groupe

#### Scenario: Invitation périmée
- **WHEN** un joueur accepte une invitation de plus d'une minute
- **THEN** elle est refusée

### Requirement: Suivre le chef
Quand le chef arrive sur un serveur de jeu, les autres membres SHALL y être envoyés, quel que soit leur proxy. Vers un lobby, ils SHALL ne le
suivre que si `followToLobby` est activé.

#### Scenario: Chef envoyé en partie
- **WHEN** le chef rejoint un serveur de jeu
- **THEN** les membres le rejoignent
