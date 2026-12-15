# Delta: plugin-api

## ADDED Requirements

### Requirement: Lecture des permissions du réseau
L'API des plugins SHALL donner, pour un joueur désigné par UUID, ses groupes, son préfixe, son suffixe et la réponse à une
permission (accordée, refusée, non définie), depuis la mémoire locale.

#### Scenario: Préfixe dans le chat
- **WHEN** un plugin de chat demande le préfixe d'un joueur du groupe `admin`
- **THEN** il reçoit le préfixe de son groupe de plus haute priorité qui en définit un
