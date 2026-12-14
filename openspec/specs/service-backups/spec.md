# service-backups Specification

## Purpose
Sauvegarder les services statiques sans les arrêter (planifié ou à la demande), conserver un historique et revenir à une
sauvegarde.

## Requirements

### Requirement: Sauvegarde planifiée
Une task statique SHALL pouvoir déclarer `spec.backup` (`schedule` cron Unix, `timeZone`, `keep`, `excludes`). Le
controller SHALL sauvegarder chaque service en marche de la task à chaque occurrence, sans l'arrêter. Modifier
`spec.backup` SHALL NOT redémarrer les services. `spec.backup` sur une task non statique SHALL être refusé.

#### Scenario: Occurrence du cron
- **WHEN** l'heure prévue arrive et que le service `survie-1` est `Running`
- **THEN** une nouvelle sauvegarde de `survie-1` est enregistrée et le service est resté en marche

#### Scenario: Controller arrêté à l'heure prévue
- **WHEN** le controller redémarre après une occurrence manquée d'un service déjà sauvegardé
- **THEN** la sauvegarde est faite au redémarrage

#### Scenario: Service arrêté
- **WHEN** l'heure prévue arrive et que le service est arrêté volontairement
- **THEN** aucune sauvegarde n'est faite et aucun échec n'est signalé

#### Scenario: Expression invalide
- **WHEN** `schedule` ou `timeZone` est invalide
- **THEN** un événement `BackupScheduleInvalid` est émis sur la task et les autres tasks restent planifiées

### Requirement: Cohérence des archives
Pour un serveur, les écritures automatiques du monde SHALL être suspendues pendant l'archive puis toujours rétablies.
Une archive incomplète SHALL NOT être enregistrée.

#### Scenario: Envoi interrompu
- **WHEN** le Pod s'arrête pendant l'envoi
- **THEN** aucune sauvegarde n'est ajoutée et un événement `BackupFailed` est émis

#### Scenario: Arrêt pendant une sauvegarde
- **WHEN** le serveur reçoit sa commande d'arrêt pendant une sauvegarde
- **THEN** la sauvegarde automatique du monde est rétablie avant l'arrêt

### Requirement: Rétention
Après une sauvegarde planifiée réussie, le controller SHALL conserver les `keep` dernières planifiées du service et
supprimer les plus anciennes. Les sauvegardes manuelles SHALL NOT être supprimées automatiquement.

#### Scenario: Huitième sauvegarde
- **WHEN** `keep` vaut 7 et qu'une huitième sauvegarde planifiée réussit
- **THEN** la plus ancienne planifiée est supprimée et les manuelles restent

### Requirement: Restauration
Un service statique SHALL pouvoir être restauré depuis l'une de ses sauvegardes : il redémarre avec les fichiers de
l'archive. Les fichiers exclus SHALL être conservés. Une restauration interrompue SHALL reprendre au démarrage suivant.

#### Scenario: Retour en arrière
- **WHEN** un fichier a été modifié et un autre ajouté après la sauvegarde, puis que celle-ci est restaurée
- **THEN** le service revient `Running`, le premier fichier a son ancien contenu et le second a disparu

#### Scenario: Archive illisible
- **WHEN** l'archive ne peut pas être téléchargée ou est invalide
- **THEN** les fichiers du service ne sont pas touchés et la préparation échoue avec `RestoreFailed`

### Requirement: Accès des Pods aux sauvegardes
Un Pod SHALL pouvoir envoyer seulement la sauvegarde que le controller vient de lui demander, et lire seulement celle
dont la restauration est en attente pour son service.

#### Scenario: Envoi non demandé
- **WHEN** un serveur envoie une archive sans demande en cours
- **THEN** l'envoi est refusé et rien n'est écrit

### Requirement: Suivi des sauvegardes
Chaque résultat SHALL être visible par un événement Kubernetes sur le service et par `ksmc_backups_total{result}`.

#### Scenario: Échec
- **WHEN** une sauvegarde échoue
- **THEN** l'événement `BackupFailed` donne la raison et le compteur `result="failure"` augmente
