## ADDED Requirements

### Requirement: Réseau sur plusieurs clusters
Un cluster déclaré `member` SHALL utiliser le NATS du cluster principal, et ses services SHALL s'y connecter avec le jeton de leur
Pod, vérifié par le controller du membre à la demande du principal. Les proxies de chaque cluster SHALL voir les serveurs de tous
les clusters du réseau.

#### Scenario: Lobby dans un membre
- **WHEN** un lobby démarre dans le cluster membre et un proxy dans le principal
- **THEN** le lobby se connecte au NATS du principal, et le proxy l'enregistre avec son adresse dans le membre

#### Scenario: Jeton d'un cluster inconnu
- **WHEN** un jeton émis par un cluster qui ne s'est pas annoncé est présenté au NATS du principal
- **THEN** la connexion est refusée
