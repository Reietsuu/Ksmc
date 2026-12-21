## ADDED Requirements

### Requirement: Commande de retour au lobby
Un proxy SHALL proposer à tous les joueurs la commande `/hub`, avec les alias `/lobby` et `/l`, qui envoie le joueur sur le service choisi par les
règles du fallback. Un joueur déjà sur un fallback de priorité au moins égale SHALL y rester. La task proxy SHALL pouvoir changer ces noms ou
désactiver la commande avec `ksmc.hub.commands`. Un nom déjà enregistré par un autre plugin du proxy SHALL lui être laissé.

#### Scenario: Retour depuis une partie
- **WHEN** un joueur sur `game-1` tape `/hub` et que `lobby-1` (8 joueurs) et `lobby-2` (3 joueurs) sont fallbacks
- **THEN** il est envoyé sur `lobby-2`

#### Scenario: Déjà au lobby
- **WHEN** un joueur sur `lobby-1` tape `/l`
- **THEN** il reste sur `lobby-1` et un message le lui dit

#### Scenario: Aucun lobby
- **WHEN** un joueur sur `game-1` tape `/lobby` et qu'aucun fallback n'est disponible
- **THEN** il reste sur `game-1` et reçoit `ksmc.no-fallback.message`
