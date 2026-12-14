# web-dashboard

## ADDED Requirements

### Requirement: Sauvegardes d'un service
La page d'un service statique SHALL lister ses sauvegardes (date, type, taille) et, avec la permission
`ksmc.service.backup`, permettre de sauvegarder maintenant, télécharger, restaurer et supprimer. Restaurer et supprimer
SHALL demander une confirmation.

#### Scenario: Compte en lecture seule
- **WHEN** un `viewer` ouvre la page d'un service statique
- **THEN** il voit la liste sans pouvoir agir
