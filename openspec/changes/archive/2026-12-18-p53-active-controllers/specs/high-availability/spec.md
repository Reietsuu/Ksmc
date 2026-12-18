## ADDED Requirements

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

## MODIFIED Requirements

### Requirement: Un seul controller actif
Avec plusieurs réplicas du controller, un seul SHALL servir l'API, écrire sur le stockage et répondre à NATS ; il réconcilie seul,
sauf la part confiée aux workers (`controller.workers`). Un controller qui perd son verrou SHALL s'arrêter immédiatement.

#### Scenario: Deux réplicas
- **WHEN** `controller.replicas` vaut 2
- **THEN** les deux Pods sont prêts, un seul porte `ksmc.io/leader=true` et reçoit le trafic du Service

#### Scenario: Verrou perdu
- **WHEN** l'actif ne peut plus renouveler son verrou
- **THEN** son processus s'arrête avant qu'un autre puisse le prendre
