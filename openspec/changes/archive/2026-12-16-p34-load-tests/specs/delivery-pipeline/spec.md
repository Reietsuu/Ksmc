## ADDED Requirements

### Requirement: Essai de charge
Le dépôt SHALL fournir un essai de charge lançable en une commande sur une seule machine, avec de vrais controller, NATS et bridges. Il SHALL
échouer si un service, un joueur ou un changement d'état est perdu.

#### Scenario: Lancement
- **WHEN** `scripts/load-kind.sh` est lancé
- **THEN** il affiche les durées et les consommations mesurées, puis supprime son cluster
