## ADDED Requirements

### Requirement: Import CloudPerms
Le module SHALL importer les groupes du fichier `permissions.json` de CloudNet et les joueurs d'un export JSON de sa base, en les fusionnant
avec l'existant, après un compte rendu facultatif qui n'écrit rien. Ce qui n'a pas d'équivalent SHALL être ignoré et cité. Les mots de passe
présents dans le fichier SHALL NOT être enregistrés.

#### Scenario: Groupe avec une interdiction
- **WHEN** un groupe CloudNet a une permission de `potency` négative
- **THEN** elle est importée comme une interdiction et le compte rendu signale la différence de règle

#### Scenario: Joueurs avant les groupes
- **WHEN** un joueur appartient à un groupe qui n'existe pas encore
- **THEN** l'appartenance est ignorée et le compte rendu demande d'importer d'abord `permissions.json`
