## ADDED Requirements

### Requirement: Bucket des groupes en lecture seule
Le controller SHALL créer le bucket `party`, lisible par les services et dont les entrées sont signées. NATS SHALL refuser les écritures
des services.

#### Scenario: Écriture par un service
- **WHEN** un service tente d'écrire dans le bucket `party`
- **THEN** NATS refuse la publication
