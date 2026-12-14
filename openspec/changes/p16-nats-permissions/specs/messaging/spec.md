## MODIFIED Requirements

### Requirement: Droits des services
Avec le NATS du chart, chaque service SHALL se connecter avec une identité propre, vérifiée par le controller, et ne
SHALL pouvoir publier que son propre rapport, ses propres événements joueurs (proxies) et les messages ouverts aux
services (channels, actions joueurs, bucket `shared`). Il ne SHALL recevoir que les messages qui le concernent.
Publier des événements cloud ou des commandes console SHALL rester réservé au controller et à ses modules.

#### Scenario: Usurpation
- **WHEN** un plugin tente de publier un événement `service.started` falsifié
- **THEN** la publication est refusée par le transport

#### Scenario: Rapport d'un autre service
- **WHEN** un plugin de `lobby-1` publie un rapport au nom de `game-1`, par le sujet ou par le contenu
- **THEN** l'état de `game-1` ne change pas

#### Scenario: Controller absent
- **WHEN** un service se connecte alors que le controller est arrêté
- **THEN** il réessaie et se connecte au retour du controller, sans redémarrer

## ADDED Requirements

### Requirement: Messages relayés
Les commandes console, rapports, annonces et actions joueurs SHALL être ignorés lorsqu'ils sont livrés par JetStream.
Une commande console SHALL aussi être ignorée si elle provient d'une réponse à une requête.

#### Scenario: Commande livrée par un consommateur
- **WHEN** un plugin crée un consommateur JetStream qui livre `op attacker` sur le sujet de commande de `game-1`
- **THEN** `game-1` n'exécute pas la commande

### Requirement: Transition depuis le compte partagé
Les services démarrés avant la mise à jour SHALL rester connectés avec l'ancien compte partagé jusqu'à leur redémarrage ;
les nouveaux Pods ne SHALL plus recevoir son mot de passe.

#### Scenario: Mise à jour du chart
- **WHEN** le chart passe de la v0.2 à la version courante avec un service en marche
- **THEN** ce service reste `Running` et ses données sont conservées
