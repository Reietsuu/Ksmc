# Delta: connection-signs

## MODIFIED Requirements

### Requirement: Connexion au clic
Un clic sur un panneau SHALL envoyer le joueur vers le service affiché. Un service en démarrage ou en maintenance SHALL être refusé avec
un message, sauf contournement de la maintenance. Un service plein SHALL mettre le joueur en file si la file d'attente est active, et
SHALL être refusé sinon.

#### Scenario: Clic sur un service ouvert
- **WHEN** un joueur clique sur le panneau de `bedwars-2`
- **THEN** il est transféré sur `bedwars-2`

#### Scenario: Clic sur un service plein
- **WHEN** la file d'attente est active et qu'un joueur clique sur le panneau d'un service plein
- **THEN** il est mis en file pour la task de ce service
