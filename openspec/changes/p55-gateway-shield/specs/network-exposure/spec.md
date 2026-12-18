## ADDED Requirements

### Requirement: Répartiteur sur le port des nœuds
Avec `expose.gateway.hostPort`, le répartiteur SHALL écouter sur ce port de chaque nœud qui le porte, un répartiteur par nœud au
plus, et le Service de la task SHALL être de type ClusterIP. L'adresse réelle des joueurs SHALL arriver aux proxies.

#### Scenario: Joueur par le port du nœud
- **WHEN** un joueur se connecte à l'adresse du nœud sur `hostPort`
- **THEN** il entre en jeu, et le proxy voit son adresse, pas celle d'un Pod

### Requirement: Anti-DDoS devant le répartiteur
Avec `expose.gateway.shield`, le répartiteur SHALL fermer sans les lire les connexions dont l'adresse n'est ni dans la liste du
fournisseur ni dans `cidrs`, et SHALL lire l'en-tête PROXY protocol des autres. La liste du fournisseur SHALL être intégrée et
relue périodiquement ; une lecture ratée SHALL garder la précédente.

#### Scenario: Connexion directe refusée
- **WHEN** une adresse hors de la liste se connecte au répartiteur
- **THEN** la connexion est fermée et le refus est journalisé

#### Scenario: Joueur passé par l'anti-DDoS
- **WHEN** un serveur de l'anti-DDoS se connecte avec l'en-tête PROXY d'un joueur
- **THEN** le proxy reçoit l'adresse du joueur
