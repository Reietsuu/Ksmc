## ADDED Requirements

### Requirement: Mise à jour directe depuis une ancienne version
Le chart SHALL pouvoir être mis à jour directement vers la version courante depuis chaque version mineure prise en charge, listée dans la
documentation. Les comptes, les volumes, les services statiques et leurs fichiers, et les données du controller SHALL être conservés.

#### Scenario: Cluster resté sur une ancienne version
- **WHEN** un administrateur met à jour les CRDs puis le chart depuis une version prise en charge, sans passer par les versions intermédiaires
- **THEN** le controller démarre, le service statique retrouve ses fichiers et les comptes gardent leur mot de passe

#### Scenario: Préparation d'une version
- **WHEN** une PR change la version du chart
- **THEN** la mise à jour est essayée depuis chaque version mineure prise en charge
