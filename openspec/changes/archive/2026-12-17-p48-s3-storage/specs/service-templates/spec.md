## ADDED Requirements

### Requirement: Stockage S3
L'installation SHALL pouvoir placer les templates `storage`, les logiciels téléchargés et les sauvegardes dans un bucket compatible S3.
Au premier démarrage avec ce bucket, les templates du volume SHALL y être envoyés puis retirés du volume, et les sauvegardes existantes
SHALL y être recopiées.

#### Scenario: Passage au bucket
- **WHEN** une installation qui a des templates sur son volume est mise à jour avec `storage.s3`
- **THEN** ses templates sont lisibles et modifiables par l'API, se trouvent dans le bucket, et ne sont plus sur le volume
