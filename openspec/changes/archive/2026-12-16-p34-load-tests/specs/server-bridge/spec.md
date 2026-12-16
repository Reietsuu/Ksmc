## ADDED Requirements

### Requirement: Tenue en charge
La connexion d'un joueur SHALL NOT demander un nombre d'échanges proportionnel au nombre de joueurs en ligne. Le traitement lent du rapport d'un
service SHALL NOT retarder celui des autres.

#### Scenario: Arrivée massive
- **WHEN** 2000 joueurs se connectent à la suite sur 4 proxies devant 200 serveurs
- **THEN** tous sont connectés et visibles dans l'API sans que le temps de connexion augmente avec leur nombre
