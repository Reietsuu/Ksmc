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

### Requirement: Copie hors du cluster
Si un stockage compatible S3 est configuré, le controller SHALL y copier chaque sauvegarde, y compris celles qui existaient avant, et SHALL
indiquer pour chacune si sa copie est faite. Une panne de ce stockage SHALL NOT faire échouer une sauvegarde ; les copies manquantes SHALL
être rattrapées.

#### Scenario: Stockage distant en panne
- **WHEN** le stockage distant ne répond pas pendant une sauvegarde
- **THEN** la sauvegarde réussit, un événement `BackupCopyFailed` est émis et la copie est faite après la panne

### Requirement: Sauvegardes lues depuis leur copie
Une sauvegarde absente du volume du controller SHALL rester listée, téléchargeable et restaurable depuis sa copie. Le controller SHALL
supprimer une copie seulement lors d'une suppression demandée ou de la rotation.

#### Scenario: Volume perdu
- **WHEN** le volume du controller est perdu et que le controller redémarre avec un volume vide et la même configuration
- **THEN** les sauvegardes copiées sont listées et un service peut être restauré depuis l'une d'elles

#### Scenario: Rotation
- **WHEN** une nouvelle sauvegarde planifiée dépasse `keep`
- **THEN** la plus ancienne est supprimée du volume et du stockage distant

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

### Requirement: Snapshots de volume
Une task statique SHALL pouvoir demander un snapshot CSI du volume de chaque service au même horaire que ses sauvegardes
(`spec.backup.volumeSnapshots`), avec la rétention `keep`, et `archives: false` SHALL supprimer les archives de fichiers. Pendant la
prise, un serveur démarré SHALL suspendre ses écritures et les reprendre après la prise, ou seul après un délai. La restauration SHALL
recréer le volume du service depuis le snapshot puis redémarrer le service.

#### Scenario: Snapshot d'un serveur démarré
- **WHEN** un snapshot est demandé pour un service statique démarré
- **THEN** le serveur suspend ses écritures, le snapshot est créé, puis les écritures reprennent

#### Scenario: Restauration
- **WHEN** l'utilisateur restaure un snapshot prêt d'un service
- **THEN** le service s'arrête, son volume est recréé depuis le snapshot, et il redémarre avec les fichiers du snapshot

#### Scenario: Rétention
- **WHEN** un service a plus de snapshots planifiés que `keep`
- **THEN** les plus anciens planifiés sont supprimés et les manuels restent
