# Delta: module-system

## ADDED Requirements

### Requirement: Demandes des services
Un module SHALL pouvoir traiter les demandes des services en connaissant le nom, la task et l'environnement de l'émetteur, établis par
le controller et non par le contenu de la demande. L'abonnement SHALL cesser à la désactivation du module.

#### Scenario: Service inconnu
- **WHEN** une demande vient d'un service absent de Kubernetes
- **THEN** elle n'atteint pas le module
