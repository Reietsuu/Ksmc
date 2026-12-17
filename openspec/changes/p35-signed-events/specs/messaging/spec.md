## ADDED Requirements

### Requirement: Événements cloud signés
Le controller SHALL signer chaque événement cloud. Les bridges, les modules et l'API d'événements SHALL ignorer un événement non signé,
altéré, publié sous un autre type ou rejoué.

#### Scenario: Faux événement relayé
- **WHEN** un service fait livrer par JetStream un événement `service.deleted` inventé
- **THEN** aucun module ni plugin ne le reçoit

#### Scenario: Vrai événement rejoué
- **WHEN** un service fait recopier dans le stream un événement déjà publié
- **THEN** les abonnés ne le reçoivent qu'une fois

### Requirement: Bucket des services signé
Le controller SHALL signer les entrées du bucket `services` et leurs suppressions. Les bridges et les modules SHALL ignorer une entrée ou
une suppression non signée, recopiée d'une autre clé ou plus ancienne que celle déjà reçue. Les services démarrés avant la mise à jour
SHALL continuer de lire ces entrées.

#### Scenario: Fausse adresse
- **WHEN** un service fait écrire par JetStream une autre adresse pour `lobby-1`
- **THEN** les proxies continuent d'envoyer les joueurs vers la vraie adresse

#### Scenario: Suppression falsifiée
- **WHEN** un service fait écrire par JetStream un marqueur de suppression pour `lobby-1`
- **THEN** `lobby-1` reste enregistré dans les proxies
