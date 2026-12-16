## ADDED Requirements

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
