## ADDED Requirements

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
