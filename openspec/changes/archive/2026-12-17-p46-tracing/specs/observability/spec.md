## ADDED Requirements

### Requirement: Traçage OpenTelemetry
Le controller SHALL pouvoir envoyer en OTLP un span par réconciliation et un span serveur par requête de l'API, désactivés par défaut.
Un span de requête SHALL reprendre le contexte W3C `traceparent` de l'appelant, et un échec SHALL marquer le span en erreur.

#### Scenario: Requête tracée
- **WHEN** le traçage est activé et un client appelle `GET /api/v1/tasks/lobby` avec un en-tête `traceparent`
- **THEN** un span `GET /api/v1/tasks/{name}` est envoyé dans la trace de l'appelant, avec le code de retour

#### Scenario: Réconciliation en échec
- **WHEN** une réconciliation lève une exception
- **THEN** son span est en erreur et contient l'exception
