# Delta: messaging

## ADDED Requirements

### Requirement: Bucket des permissions en lecture seule
Le controller SHALL créer le bucket `permissions`. Les services SHALL pouvoir le lire et NATS SHALL refuser leurs écritures. Chaque entrée SHALL être signée par le controller ; une
entrée non signée, recopiée d'une autre clé ou plus ancienne que celle déjà reçue SHALL être ignorée.

#### Scenario: Serveur de jeu compromis
- **WHEN** un service tente d'écrire dans le bucket `permissions`
- **THEN** NATS refuse la publication

#### Scenario: Écriture détournée
- **WHEN** un service fait relayer par JetStream une entrée qu'il a inventée
- **THEN** aucun proxy ni serveur ne l'applique, et le module rétablit l'entrée d'origine
