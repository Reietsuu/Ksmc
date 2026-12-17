## ADDED Requirements

### Requirement: Sauvegardes incrémentales
`spec.backup.fullEvery` SHALL fixer la fréquence des sauvegardes planifiées complètes (défaut 1 : toutes). Les autres SHALL ne stocker que
les fichiers nouveaux ou modifiés depuis la dernière complète. Téléchargée ou restaurée, une sauvegarde incrémentale SHALL donner exactement
les fichiers présents au moment où elle a été faite. Les sauvegardes manuelles SHALL toujours être complètes.

#### Scenario: Peu de changements
- **WHEN** `fullEvery` vaut 7, qu'une complète existe et qu'un seul fichier a changé
- **THEN** la sauvegarde suivante ne stocke que ce fichier

#### Scenario: Fichier supprimé
- **WHEN** un fichier présent dans la complète a été supprimé avant l'incrémentale, puis que celle-ci est restaurée
- **THEN** ce fichier est absent

#### Scenario: Complète encore utilisée
- **WHEN** une incrémentale conservée dépend d'une complète
- **THEN** la rotation garde cette complète et sa suppression à la demande est refusée avec une explication

#### Scenario: Complète perdue
- **WHEN** la complète d'une incrémentale ne peut plus être lue
- **THEN** la restauration échoue sans toucher aux fichiers du service et la sauvegarde planifiée suivante est complète
