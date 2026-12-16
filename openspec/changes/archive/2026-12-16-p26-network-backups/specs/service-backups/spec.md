## ADDED Requirements

### Requirement: Sauvegarde du réseau
Le controller SHALL pouvoir sauvegarder, à la demande ou selon un cron, les templates, les données des modules et les ressources Ksmc (tasks,
groupes, templates, logiciels, modules) dans une archive. Les `keep` dernières planifiées SHALL être conservées. Les archives SHALL être
copiées hors du cluster si cette copie est configurée, et SHALL être accessibles aux seuls comptes ayant `ksmc.network.backup`.

#### Scenario: Compte opérateur
- **WHEN** un compte du rôle `operator` demande la liste ou une archive
- **THEN** l'accès est refusé

### Requirement: Restauration du réseau
Restaurer SHALL d'abord sauvegarder l'état actuel, puis remplacer les templates, les données des modules et les ressources sauvegardées, y
compris dans un autre cluster. Une archive illisible SHALL NOT modifier quoi que ce soit. Une restauration interrompue SHALL reprendre.

#### Scenario: Cluster perdu
- **WHEN** Ksmc est réinstallé dans un cluster vide et qu'une sauvegarde du réseau est restaurée
- **THEN** les templates, les tasks, les groupes, les permissions et les sanctions sont de retour

#### Scenario: Archive invalide
- **WHEN** le fichier envoyé n'est pas une sauvegarde du réseau
- **THEN** il est refusé avec une explication
