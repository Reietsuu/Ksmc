# Proposal

## Why

Tous les services partagent le compte NATS `service`. Un serveur compromis, ou un simple plugin malveillant, peut
publier le rapport (joueurs, état) d'un autre service, de faux événements joueurs, lire les réponses destinées aux
autres, et même faire exécuter une commande console ailleurs en la faisant livrer par un consommateur JetStream
(vérifié avec NATS 2.15.1). C'est la principale faiblesse de sécurité connue de la v0.2.

## What Changes

- **Identité NATS par service** : chaque service se connecte avec le jeton de son Pod ; le controller le vérifie
  (Auth Callout de NATS) et n'accorde que les sujets de ce service.
- **Messages relayés écartés** : les commandes console, rapports, annonces et actions joueurs livrés par JetStream ou
  par une réponse à une requête sont ignorés.
- Le controller se fie au sujet d'un rapport ou d'un événement joueur, plus à son contenu.
- Le mot de passe partagé n'est plus donné aux Pods. Le compte `service` reste accepté pour les services démarrés
  avant la mise à jour.

**Hors périmètre** : NATS externe (comptes gérés par son administrateur) ; séparation en comptes NATS distincts.
**Laissé ouvert** : suppression du compte `service` dans une version ultérieure.

## Capabilities

### New Capabilities

Aucune.

### Modified Capabilities
- `messaging` : droits accordés service par service, refus des messages relayés.

## Impact

- `ksmc-messaging-nats` : `ServicePermissions`, `Origin`, connexion par jeton. `ksmc-wire` : sujet `pev.<proxy>.<type>`.
- `ksmc-controller` : `NatsAuthCallout`, `NKey`, Secret `ksmc-nats-callout`. `ksmc-wrapper`, `ksmc-bridge-common` : jeton.
- Chart : `auth_callout` dans la configuration NATS. Docs : MESSAGING, ROADMAP. Aucune dépendance nouvelle.
