## ADDED Requirements

### Requirement: Bucket de la liste des joueurs en lecture seule
Le controller SHALL créer le bucket `tablist`, lisible par les services et dont les entrées sont signées. NATS SHALL refuser les écritures
des services.

#### Scenario: Écriture par un service
- **WHEN** un service tente d'écrire dans le bucket `tablist`
- **THEN** NATS refuse la publication
