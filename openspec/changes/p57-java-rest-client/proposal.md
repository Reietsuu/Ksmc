# Proposal

## Why

Le propriétaire veut piloter Ksmc depuis du code Java (bot, plugin, outil maison) sans écrire les requêtes HTTP, la
connexion et le renouvellement de session à la main. La CLI a son propre client, interne et en Java 21 : il n'est pas
réutilisable dans un plugin.

## What Changes

- Nouvelle bibliothèque publiée `io.ksmc:ksmc-client` (bytecode Java 8, seule dépendance Gson) qui couvre **toutes** les
  opérations de `/api/v1` (liste figée `api/rest-v1.txt`) : ressources, actions des services et des joueurs, fichiers et
  archives des templates, logiciels envoyés, sauvegardes, comptes, rôles, jetons, audit, niveaux de log.
- Connexion par jeton d'API ou par nom et mot de passe, session renouvelée automatiquement.
- Erreurs de l'API rendues comme exception typée (`code`, `message`, `details`, statut HTTP).
- Flux d'événements (Server-Sent Events, reprise après coupure) sur toutes les versions de Java ; console et événements en
  WebSocket à partir de Java 11.
- Un test vérifie que chaque opération de `api/rest-v1.txt` a sa méthode dans le client.

## Capabilities

### New Capabilities
- `java-rest-client` : client Java de l'API REST.

## Impact

Nouveau module `ksmc-client`, docs (`API.md`), feuille de route. Aucun changement du controller ni de l'API.
