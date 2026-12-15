## ADDED Requirements

### Requirement: Essais des bridges moddés sur de vrais serveurs
Le pipeline SHALL lancer les bridges Fabric et NeoForge dans de vrais serveurs Minecraft, sur chaque version de Minecraft annoncée,
dernière version stable comprise, et SHALL échouer si un contrôle échoue ou si le serveur ne va pas au bout des contrôles.
Un échec sur une version bêta SHALL être signalé sans bloquer. Ces essais SHALL pouvoir être lancés seuls, sans cluster.

#### Scenario: Version de Minecraft incompatible
- **WHEN** une nouvelle version stable de Minecraft fait planter le serveur avec le bridge
- **THEN** la CI est rouge et nomme la plateforme et la version en cause

#### Scenario: Bêta de NeoForge incompatible
- **WHEN** un contrôle échoue sur une version bêta de NeoForge
- **THEN** la CI affiche un avertissement et n'est pas bloquée par cet échec
