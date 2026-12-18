# network-exposure Specification

## Purpose
Rendre le réseau joignable depuis l'extérieur du cluster de façon configurable, en s'appuyant sur les Services Kubernetes.

## Requirements

### Requirement: Service Kubernetes par task proxy
Pour chaque task proxy, le controller SHALL créer un Service Kubernetes de type configurable (`LoadBalancer` par défaut,
`NodePort`, `ClusterIP`) qui répartit les connexions sur les proxies `Running` uniquement.

#### Scenario: NodePort
- **WHEN** la task `proxy` déclare `expose.type: NodePort` et `expose.nodePort: 30565`
- **THEN** un client Minecraft peut pinguer le réseau sur `<ip-nœud>:30565`

### Requirement: Annotations et IP source
L'exposition SHALL accepter annotations, labels, `externalTrafficPolicy` et `loadBalancerSourceRanges`, et la
task proxy SHALL pouvoir activer le PROXY protocol pour conserver l'IP réelle des joueurs.

#### Scenario: Annotations de cloud provider
- **WHEN** la task définit une annotation de load balancer
- **THEN** le Service créé porte cette annotation

### Requirement: Serveurs non exposés
Les services `server` SHALL n'être joignables que depuis l'intérieur du cluster ; le chart SHALL fournir une
NetworkPolicy optionnelle limitant l'accès au port Minecraft des serveurs aux proxies.

#### Scenario: NetworkPolicy activée
- **WHEN** `networkPolicy.enabled=true` et un Pod non-proxy tente de joindre le port 25565 d'un serveur
- **THEN** la connexion est refusée

### Requirement: Joueurs Bedrock
Une task proxy Velocity ou BungeeCord SHALL pouvoir accepter les joueurs Minecraft Bedrock par `expose.bedrock` : Geyser et Floodgate sont
installés et le port est ouvert en TCP et en UDP. Avec un seul proxy, les deux protocoles passent par le Service de la task.

#### Scenario: Proxy Bedrock
- **WHEN** une task proxy active `expose.bedrock` avec un seul proxy
- **THEN** son Service ouvre le port 19132 en TCP et en UDP, et Geyser y répond

### Requirement: Plusieurs proxies Bedrock
Avec plusieurs proxies, le TCP SHALL passer par le Service de la task et chaque proxy SHALL avoir son propre Service UDP, dont il annonce
l'adresse aux joueurs. L'API Kubernetes SHALL refuser plusieurs proxies quand chacun ne peut pas recevoir sa propre adresse.

#### Scenario: Plusieurs proxies
- **WHEN** une task de deux proxies active `expose.bedrock` avec `type: NodePort` et l'adresse des nœuds
- **THEN** chaque proxy a son Service UDP sur un port différent, et Geyser annonce l'adresse des nœuds avec ce port

#### Scenario: Plusieurs proxies sans adresse possible
- **WHEN** une task de plusieurs proxies active `expose.bedrock` avec `type: ClusterIP`
- **THEN** l'API Kubernetes la refuse avec une explication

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
