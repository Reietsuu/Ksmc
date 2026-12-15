# Delta: messaging

## ADDED Requirements

### Requirement: Bucket des sanctions en lecture seule
Le controller SHALL créer le bucket `sanctions`, lisible par les services et dont les entrées sont signées. NATS SHALL refuser les
écritures des services et les bridges SHALL ignorer toute entrée non signée.

#### Scenario: Écriture par un service
- **WHEN** un service tente d'écrire dans le bucket `sanctions`
- **THEN** NATS refuse la publication

### Requirement: Demande prouvée
Un service SHALL pouvoir adresser une demande à un module sur un sujet que NATS réserve à ce service. Le controller SHALL écarter les
messages relayés et les réponses détournées vers ce sujet.

#### Scenario: Usurpation
- **WHEN** un service publie une demande au nom d'un autre
- **THEN** NATS refuse la publication

#### Scenario: Réponse détournée
- **WHEN** un service fait répondre un autre composant sur le sujet de demande de celui-ci
- **THEN** le module ne reçoit rien
