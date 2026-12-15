# Delta: messaging

## ADDED Requirements

### Requirement: Bucket de la file d'attente en lecture seule
Le controller SHALL créer le bucket `queue`, lisible par les services et dont les entrées sont signées. NATS SHALL refuser les écritures
des services.

#### Scenario: Écriture par un service
- **WHEN** un service tente d'écrire dans le bucket `queue`
- **THEN** NATS refuse la publication
