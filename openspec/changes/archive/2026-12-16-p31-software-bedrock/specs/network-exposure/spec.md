## ADDED Requirements

### Requirement: Joueurs Bedrock
Une task proxy Velocity ou BungeeCord SHALL pouvoir accepter les joueurs Minecraft Bedrock par `expose.bedrock` : Geyser et Floodgate sont
installés et le port est ouvert en TCP et en UDP sur le Service de la task. Une telle task SHALL être limitée à un proxy.

#### Scenario: Proxy Bedrock
- **WHEN** une task proxy active `expose.bedrock`
- **THEN** son Service ouvre le port 19132 en TCP et en UDP, et Geyser y répond

#### Scenario: Plusieurs proxies
- **WHEN** une task active `expose.bedrock` avec `maxServiceCount` différent de 1
- **THEN** l'API Kubernetes la refuse avec une explication
