# Design

## Context

Le chart déploie NATS 2.15.1 avec deux comptes à mot de passe. Chaque Pod de service monte déjà un jeton projeté
(audience `ksmc`, renouvelé toutes les heures) que le controller vérifie par TokenReview pour l'API interne.

## Goals / Non-Goals

**Goals :** un service n'agit qu'en son nom ; aucun secret de plus à distribuer ; mise à jour sans couper les services.
**Non-Goals :** NATS externe ; isolation complète contre un plugin malveillant (voir Risks).

## Decisions

1. **Auth Callout.** NATS délègue au controller l'authentification des connexions hors `auth_users`. Le controller
   reconnaît le Pod (TokenReview puis labels du Pod) et répond par un JWT d'utilisateur limité à `ServicePermissions`.
   *Écartés* : une liste d'utilisateurs dans la configuration NATS (jusqu'à une minute de propagation par service) ; le
   mode opérateur JWT (incompatible avec un déploiement par Helm seul) ; la signature des rapports (ne protège qu'eux).
2. **Clé.** Le controller crée au démarrage le Secret `ksmc-nats-callout` ; le Pod NATS en lit la clé publique et attend
   donc ce Secret à la première installation. Clé et JWT faits avec le JDK (Ed25519) : la classe NKey de jnats
   exige un BouncyCastle incompatible avec celui de fabric8.
3. **Connexion tenace.** jnats ferme définitivement une connexion refusée deux fois. Or NATS refuse les services quand
   le controller est absent : `PersistentConnection` (paquet de jnats, classe parente non publique) réessaie toujours.
4. **Réponses.** Préfixe d'inbox propre à chaque service ; `resp` autorise une réponse par requête reçue.
5. **Messages relayés.** Les droits NATS portent sur l'émetteur, mais le serveur publie lui-même sur le
   `deliver_subject` d'un consommateur et sur le sujet de réponse d'une lecture directe, et un composant répond sur le
   sujet choisi par le demandeur. `Origin` reconnaît ces messages ; les commandes portent en plus un en-tête.
6. **Transition.** `service` reste dans `auth_users`, donc sans dépendance au controller : les anciens wrappers, qui
   renonceraient après deux refus, gardent leur connexion. Il ne peut pas écouter `$SYS.>`, où passent les jetons.

## Risks / Trade-offs

- **Controller arrêté** → pas de nouvelle connexion ; les connexions établies continuent, les autres réessaient.
- **Faux événement cloud ou entrée `services`** encore possibles par relais JetStream : le message stocké ne garde pas
  de trace du relais. Documenté ; à fermer avec des comptes NATS séparés (ROADMAP).
- **Image runtime personnalisée avec un ancien wrapper** → connexion refusée, à reconstruire sur le runtime courant.
