# high-availability Specification

## Purpose
Continuer à gérer les services après la panne d'un controller ou d'un serveur NATS, sans jamais avoir deux controllers actifs.

## Requirements

### Requirement: Un seul controller actif
Avec plusieurs réplicas du controller, un seul SHALL servir l'API, écrire sur le stockage et répondre à NATS ; il réconcilie seul,
sauf la part confiée aux workers (`controller.workers`). Un controller qui perd son verrou SHALL s'arrêter immédiatement.

#### Scenario: Deux réplicas
- **WHEN** `controller.replicas` vaut 2
- **THEN** les deux Pods sont prêts, un seul porte `ksmc.io/leader=true` et reçoit le trafic du Service

#### Scenario: Verrou perdu
- **WHEN** l'actif ne peut plus renouveler son verrou
- **THEN** son processus s'arrête avant qu'un autre puisse le prendre

### Requirement: Bascule automatique
Un controller en attente SHALL prendre le relais sans intervention si l'actif disparaît. Les services en marche SHALL NOT
être redémarrés par la bascule.

#### Scenario: Actif supprimé brutalement
- **WHEN** le Pod actif est supprimé sans délai de grâce
- **THEN** un autre devient actif en moins d'une minute, l'API répond et les Pods des services sont inchangés

#### Scenario: Arrêt normal
- **WHEN** le Pod actif reçoit SIGTERM
- **THEN** il rend le verrou après son arrêt et le remplaçant n'attend pas son expiration

#### Scenario: Réplica unique
- **WHEN** un seul réplica est installé
- **THEN** il devient actif au démarrage et n'est déclaré prêt qu'une fois son API prête

### Requirement: Messagerie répliquée
Quand NATS est en cluster, les streams et buckets de Ksmc SHALL être répliqués sur ses serveurs.

#### Scenario: Perte d'un serveur NATS sur trois
- **WHEN** un Pod NATS est supprimé
- **THEN** le controller reste prêt ou le redevient et les commandes aux services fonctionnent

### Requirement: Controllers actifs en parallèle
Avec `controller.workers`, les réconciliations des services, tasks, groupes et définitions de logiciels SHALL être réparties entre
le controller actif et les workers, chaque ressource étant traitée par un seul membre vivant. Quand un membre s'arrête ou ne
renouvelle plus son Lease, sa part SHALL être reprise par les autres.

#### Scenario: Partage
- **WHEN** un worker et le controller actif tournent et seize services sont créés
- **THEN** chacun en réconcilie une partie et tous les services sont réconciliés

#### Scenario: Worker arrêté
- **WHEN** le worker est retiré
- **THEN** le controller actif réconcilie les services créés ensuite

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
