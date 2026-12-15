# Delta: messaging

## ADDED Requirements

### Requirement: Bucket des panneaux en lecture seule
Le controller SHALL créer le bucket `signs`, lisible par les services et dont les entrées sont signées. NATS SHALL refuser les
écritures des services et les bridges SHALL ignorer toute entrée non signée.

#### Scenario: Écriture par un service
- **WHEN** un service tente d'écrire dans le bucket `signs`
- **THEN** NATS refuse la publication
