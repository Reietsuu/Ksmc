# deployment

## ADDED Requirements

### Requirement: Réglages de haute disponibilité du chart
Le chart SHALL permettre de choisir le nombre de réplicas du controller, le mode d'accès de son volume et un volume existant.
Avec plusieurs réplicas, il SHALL créer un PodDisruptionBudget, préférer des nœuds différents et mettre à jour les Pods un par un.

#### Scenario: Volume non partagé
- **WHEN** plusieurs réplicas sont demandés avec un volume `ReadWriteOnce` géré par le chart
- **THEN** les notes d'installation avertissent que la panne d'un nœud n'est pas couverte
