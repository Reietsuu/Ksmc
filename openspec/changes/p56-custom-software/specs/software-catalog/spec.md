## ADDED Requirements

### Requirement: Logiciel envoyé par l'utilisateur
Une `SoftwareDefinition` de résolveur `upload` SHALL utiliser les JAR envoyés au controller pour elle, une version par envoi.
Une version non envoyée SHALL faire échouer le service avec la raison `SoftwareResolutionFailed`.

#### Scenario: Spigot compilé localement
- **WHEN** l'utilisateur envoie `spigot-1.21.4.jar` comme version `1.21.4` de la définition `mon-spigot` de résolveur `upload`
- **THEN** un service `mon-spigot` `1.21.4` démarre avec ce JAR sans téléchargement externe

#### Scenario: Version absente
- **WHEN** un service demande `mon-spigot` version `1.20.1` qui n'a pas été envoyée
- **THEN** le service passe en phase `Failed` avec la raison `SoftwareResolutionFailed`

### Requirement: Fork construit depuis git
Une `SoftwareDefinition` de résolveur `git` SHALL construire le JAR dans un Job à partir d'un dépôt et d'une ref dérivée de la
version, une seule fois par ref, avec des identifiants lus dans un Secret quand le dépôt est privé. Une construction SHALL
pouvoir être relancée à la demande.

#### Scenario: Fork de Paper
- **WHEN** un service utilise la définition `mon-fork` (résolveur `git`, `ref: ver/{version}`) en version `1.21.4`
- **THEN** un Job clone la ref `ver/1.21.4`, lance la commande de construction, le service est `Preparing` puis `Running` avec le JAR produit

#### Scenario: Branche mise à jour
- **WHEN** l'utilisateur lance `ksmc software rebuild mon-fork 1.21.4`
- **THEN** l'artefact est supprimé et le prochain service démarré déclenche une nouvelle construction
