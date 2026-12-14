# cli

## ADDED Requirements

### Requirement: Commandes de sauvegarde
La CLI SHALL fournir `ksmc service backup` avec `list`, `create`, `download`, `restore` et `delete`.

#### Scenario: Restaurer
- **WHEN** l'utilisateur lance `ksmc service backup restore survie-1 20261214-030000`
- **THEN** la restauration est demandée à l'API et la CLI annonce le redémarrage du service
