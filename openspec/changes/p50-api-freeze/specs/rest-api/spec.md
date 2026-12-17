## ADDED Requirements

### Requirement: API figée
À partir de la v1.0.0, aucune opération de l'API REST `/api/v1`, aucun type ni membre public de l'API des modules, des messages et de
l'API des plugins SHALL disparaître ou changer de signature avant une v2. Le build SHALL échouer si l'API publique diffère de la référence
commitée.

#### Scenario: Méthode retirée
- **WHEN** une PR retire une méthode publique de `ksmc-plugin-api`
- **THEN** `./gradlew check` échoue en la signalant comme incompatible

#### Scenario: Opération ajoutée
- **WHEN** une PR ajoute une opération REST et l'inscrit dans `api/rest-v1.txt`
- **THEN** le build passe
