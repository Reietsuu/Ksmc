# rest-api

## ADDED Requirements

### Requirement: Sauvegardes des services
L'API SHALL permettre de lister, créer, télécharger, supprimer et restaurer les sauvegardes d'un service sous
`/api/v1/services/{name}/backups`. La liste SHALL demander `ksmc.service.read` ; toute autre opération
`ksmc.service.backup`.

#### Scenario: Sauvegarde à la demande
- **WHEN** un opérateur envoie `POST /api/v1/services/survie-1/backups`
- **THEN** la réponse est 202 avec l'identifiant de la sauvegarde, visible dans la liste une fois terminée

#### Scenario: Service non statique
- **WHEN** la sauvegarde d'un service dynamique est demandée
- **THEN** la réponse est 409 `NotStatic`

#### Scenario: Lecteur
- **WHEN** un compte `viewer` télécharge une sauvegarde
- **THEN** la réponse est 403
