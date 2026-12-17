# messaging Specification

## Purpose
Permettre à tout composant Ksmc (controller, modules, wrapper, plugins sur les serveurs et proxies)
d'échanger simplement des messages typés, avec ciblage, réponses et stockage partagé.

## Requirements

### Requirement: Message de channel
Un message SHALL contenir : `channel`, `message` (type), `data` (JSON libre), `sender` (type + nom du composant),
`target`, un identifiant unique et la version du protocole.

#### Scenario: Diffusion simple
- **WHEN** un plugin de `lobby-1` envoie sur le channel `chat` le message `broadcast` à la cible `all`
- **THEN** tous les abonnés au channel `chat` dans le namespace reçoivent le message avec `sender = service/lobby-1`

### Requirement: Ciblage
La cible SHALL pouvoir être `all`, `service:<nom>`, `task:<nom>`, `environment:<proxy|server>` ou `controller` ;
seuls les composants correspondants SHALL recevoir le message.

#### Scenario: Ciblage d'une task
- **WHEN** un module envoie un message à `task:bedwars`
- **THEN** seuls les services de la task `bedwars` le reçoivent

### Requirement: Requête et réponse
L'émetteur SHALL pouvoir envoyer une requête et attendre une réponse jusqu'à un timeout (défaut 5 s) ; sans réponse,
il SHALL recevoir une erreur de timeout explicite.

#### Scenario: Requête sans répondeur
- **WHEN** une requête est envoyée sur un channel sans abonné avec un timeout de 1 s
- **THEN** l'émetteur reçoit une erreur `NoResponders` ou `Timeout` en moins de 2 s

### Requirement: Isolation par namespace
Les messages SHALL être isolés par namespace Kubernetes : un composant ne reçoit jamais les messages d'un autre namespace.

#### Scenario: Deux installations
- **WHEN** deux namespaces `prod` et `test` utilisent le même serveur NATS
- **THEN** un message `all` envoyé dans `test` n'est pas reçu dans `prod`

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

### Requirement: Stockage clé-valeur partagé
Le système SHALL fournir des buckets clé-valeur nommés (lire, écrire, supprimer, comparer-et-écrire, surveiller
les changements), avec TTL optionnel, accessibles aux modules et plugins.

#### Scenario: Compteur partagé
- **WHEN** deux services font un comparer-et-écrire concurrent sur la même clé
- **THEN** un seul réussit et l'autre reçoit un conflit de révision

### Requirement: Transport remplaçable
Le transport SHALL être sélectionnable par configuration ; NATS est le transport par défaut et un module SHALL pouvoir fournir un autre transport.

#### Scenario: Transport par défaut
- **WHEN** aucune configuration de transport n'est fournie
- **THEN** controller et services utilisent NATS à l'URL fournie par le chart

### Requirement: Commandes console par messagerie
Le controller SHALL pouvoir envoyer une commande console à un service ; le wrapper SHALL l'écrire sur l'entrée standard du serveur et accuser réception.

#### Scenario: Commande à distance
- **WHEN** le controller envoie `say hi` à `lobby-1`
- **THEN** le serveur `lobby-1` exécute la commande et le controller reçoit l'accusé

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

### Requirement: Bucket des permissions en lecture seule
Le controller SHALL créer le bucket `permissions`. Les services SHALL pouvoir le lire et NATS SHALL refuser leurs écritures. Chaque entrée SHALL être signée par le controller ; une
entrée non signée, recopiée d'une autre clé ou plus ancienne que celle déjà reçue SHALL être ignorée.

#### Scenario: Serveur de jeu compromis
- **WHEN** un service tente d'écrire dans le bucket `permissions`
- **THEN** NATS refuse la publication

#### Scenario: Écriture détournée
- **WHEN** un service fait relayer par JetStream une entrée qu'il a inventée
- **THEN** aucun proxy ni serveur ne l'applique, et le module rétablit l'entrée d'origine

### Requirement: Bucket des panneaux en lecture seule
Le controller SHALL créer le bucket `signs`, lisible par les services et dont les entrées sont signées. NATS SHALL refuser les
écritures des services et les bridges SHALL ignorer toute entrée non signée.

#### Scenario: Écriture par un service
- **WHEN** un service tente d'écrire dans le bucket `signs`
- **THEN** NATS refuse la publication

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

### Requirement: Bucket de la file d'attente en lecture seule
Le controller SHALL créer le bucket `queue`, lisible par les services et dont les entrées sont signées. NATS SHALL refuser les écritures
des services.

#### Scenario: Écriture par un service
- **WHEN** un service tente d'écrire dans le bucket `queue`
- **THEN** NATS refuse la publication

### Requirement: Bucket de la liste des joueurs en lecture seule
Le controller SHALL créer le bucket `tablist`, lisible par les services et dont les entrées sont signées. NATS SHALL refuser les écritures
des services.

#### Scenario: Écriture par un service
- **WHEN** un service tente d'écrire dans le bucket `tablist`
- **THEN** NATS refuse la publication

### Requirement: Bucket des groupes en lecture seule
Le controller SHALL créer le bucket `party`, lisible par les services et dont les entrées sont signées. NATS SHALL refuser les écritures
des services.

#### Scenario: Écriture par un service
- **WHEN** un service tente d'écrire dans le bucket `party`
- **THEN** NATS refuse la publication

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

### Requirement: Registre des joueurs signé
Chaque proxy SHALL signer les entrées du bucket `players` qu'il écrit et leurs suppressions, avec une clé que le controller publie dans le
registre des services. Les proxies, les modules, l'API et les plugins SHALL ignorer une entrée non signée, altérée, recopiée sous un autre
joueur, signée par un autre proxy que celui qu'elle nomme, ou rejouée. Les proxies démarrés avant la mise à jour SHALL continuer de lire et
d'écrire le registre.

#### Scenario: Joueur inventé
- **WHEN** un serveur fait écrire par JetStream une entrée qui place Steve sur `proxy-1`
- **THEN** Steve n'apparaît pas en ligne et peut se connecter

#### Scenario: Fausse déconnexion
- **WHEN** un serveur fait écrire par JetStream une suppression pour un joueur en ligne
- **THEN** les proxies le voient toujours en ligne

#### Scenario: Panne du controller
- **WHEN** le controller est arrêté assez longtemps pour que le registre des services expire
- **THEN** les proxies continuent de reconnaître les joueurs des autres proxies
