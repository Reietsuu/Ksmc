# Delta: module-system

## ADDED Requirements

### Requirement: Copie signée vers les services
Un module SHALL pouvoir faire copier un jeu d'entrées dans un bucket signé. La copie SHALL être rétablie après une coupure de NATS ou
une altération, SHALL survivre à l'arrêt du controller, et SHALL être vidée seulement si le module est désactivé ou supprimé.

#### Scenario: Bascule du controller
- **WHEN** le controller s'arrête et qu'un autre prend le relais
- **THEN** les services gardent les entrées sans interruption
