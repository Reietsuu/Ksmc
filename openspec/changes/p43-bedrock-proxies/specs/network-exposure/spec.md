## MODIFIED Requirements

### Requirement: Joueurs Bedrock
Une task proxy Velocity ou BungeeCord SHALL pouvoir accepter les joueurs Minecraft Bedrock par `expose.bedrock` : Geyser et Floodgate sont
installés et le port est ouvert en TCP et en UDP. Avec un seul proxy, les deux protocoles passent par le Service de la task. Avec plusieurs
proxies, le TCP SHALL passer par le Service de la task et chaque proxy SHALL avoir son propre Service UDP, dont il annonce l'adresse aux
joueurs. L'API Kubernetes SHALL refuser plusieurs proxies quand chacun ne peut pas recevoir sa propre adresse.

#### Scenario: Proxy Bedrock
- **WHEN** une task proxy active `expose.bedrock` avec un seul proxy
- **THEN** son Service ouvre le port 19132 en TCP et en UDP, et Geyser y répond

#### Scenario: Plusieurs proxies
- **WHEN** une task de deux proxies active `expose.bedrock` avec `type: NodePort` et l'adresse des nœuds
- **THEN** chaque proxy a son Service UDP sur un port différent, et Geyser annonce l'adresse des nœuds avec ce port

#### Scenario: Plusieurs proxies sans adresse possible
- **WHEN** une task de plusieurs proxies active `expose.bedrock` avec `type: ClusterIP`
- **THEN** l'API Kubernetes la refuse avec une explication
