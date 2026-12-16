## ADDED Requirements

### Requirement: Langue du dashboard
Le dashboard et les pages des modules fournis SHALL exister en français et en anglais. La langue SHALL suivre celle du navigateur, avec
l'anglais par défaut, et l'utilisateur SHALL pouvoir la changer ; son choix SHALL être conservé.

#### Scenario: Changement de langue
- **WHEN** l'utilisateur appuie sur le bouton « English »
- **THEN** l'interface et la page de module ouverte passent en anglais, et y restent à la prochaine visite

## MODIFIED Requirements

### Requirement: Utilisabilité
Le dashboard SHALL être utilisable sur mobile (largeur 375 px), proposer un thème sombre, et avoir tous ses textes dans des fichiers de traduction.

#### Scenario: Mobile
- **WHEN** le dashboard est ouvert sur un écran de 375 px
- **THEN** la navigation et les tableaux restent utilisables sans défilement horizontal de la page
