## ADDED Requirements

### Requirement: Répartiteur Ksmc
Une task proxy SHALL pouvoir placer des répartiteurs Ksmc devant ses proxies par `expose.gateway`. Le Service de la task SHALL alors
mener aux répartiteurs, qui SHALL envoyer chaque connexion au proxy prêt le moins rempli, jamais à un proxy arrêté, en cours d'arrêt ou
supprimé, et SHALL transmettre l'adresse du joueur en PROXY protocol.

#### Scenario: Deux joueurs
- **WHEN** deux joueurs se connectent l'un après l'autre à une task de deux proxies vides avec `expose.gateway`
- **THEN** chaque proxy reçoit un joueur

#### Scenario: Proxy qui s'arrête
- **WHEN** un proxy est voulu arrêté
- **THEN** aucune nouvelle connexion ne lui est envoyée

#### Scenario: Avec Bedrock
- **WHEN** une task pose `expose.gateway` et `expose.bedrock`
- **THEN** l'API Kubernetes la refuse
