# java-rest-client Specification

## Purpose
Permettre à du code Java (bot, outil, plugin, de Java 8 à aujourd'hui) d'appeler toute l'API REST du controller sans
écrire les requêtes HTTP, la connexion ni le renouvellement de session.

## Requirements

### Requirement: Client Java de toute l'API REST
La bibliothèque `ksmc-client` SHALL proposer une méthode pour chaque opération de `/api/v1` listée dans `api/rest-v1.txt`,
SHALL fonctionner sur Java 8 et plus, et SHALL n'avoir que Gson comme dépendance, en se limitant à l'API de Gson 2.2.4
(version fournie par Spigot 1.8.8, chargée avant celle du plugin).

#### Scenario: Commande depuis un plugin
- **WHEN** un plugin Spigot 1.8 crée `KsmcClient.builder(url).token(jeton).build()` et appelle `services().command("lobby-1", "say salut")`
- **THEN** la commande est envoyée au service, comme `ksmc service cmd lobby-1 "say salut"`

#### Scenario: Plugin sur Spigot 1.8.8
- **WHEN** un plugin d'un serveur Spigot 1.8.8 (Gson 2.2.4) appelle `services().list()`
- **THEN** l'appel réussit avec le Gson du serveur, sans `NoSuchMethodError`

#### Scenario: Opération ajoutée sans méthode
- **WHEN** une opération est ajoutée à `api/rest-v1.txt` sans méthode correspondante dans le client
- **THEN** le build échoue

### Requirement: Session gérée par le client
Connecté par nom et mot de passe, le client SHALL ouvrir la session à la première requête et la renouveler quand l'API répond
401, sans intervention de l'appelant. Une erreur de l'API SHALL être levée comme `KsmcApiException` avec son statut HTTP, son
`code`, son `message` et ses `details`.

#### Scenario: Jeton d'accès expiré
- **WHEN** le jeton d'accès expire entre deux appels
- **THEN** le client renouvelle la session et l'appel réussit

#### Scenario: Permission manquante
- **WHEN** un compte `viewer` appelle `services().delete("lobby-1")`
- **THEN** une `KsmcApiException` de statut 403 et de code `Forbidden` est levée

### Requirement: Flux temps réel
Le client SHALL recevoir les événements du cloud par Server-Sent Events sur toute version de Java, avec reprise après une
coupure sans perte (`Last-Event-ID`). À partir de Java 11, il SHALL ouvrir la console d'un service et le flux d'événements en
WebSocket.

#### Scenario: Coupure réseau
- **WHEN** la connexion du flux d'événements est coupée puis rétablie
- **THEN** le client reprend après le dernier événement reçu et l'appelant reçoit les événements manqués
