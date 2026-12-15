## ADDED Requirements

### Requirement: Fichier envoyé à un module
Une commande CLI de module SHALL pouvoir déclarer un argument fichier, dont le contenu, décompressé s'il est en gzip, est envoyé comme corps
de la requête. Un corps trop gros SHALL être refusé avec 413.

#### Scenario: Fichier compressé
- **WHEN** un utilisateur passe un fichier `.json.gz` à une commande qui attend un fichier
- **THEN** le module reçoit le texte décompressé
