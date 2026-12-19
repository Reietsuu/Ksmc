# Design

## Bibliothèque

- Module `ksmc-client`, paquet `io.ksmc.client`, bytecode **Java 8** comme `ksmc-plugin-api` : utilisable dans un plugin
  Spigot 1.8, un proxy, un bot ou une application Java 21. Publié comme les autres bibliothèques (`ksmc.publish`) et signatures
  publiques figées (`ksmc.api-signatures`, `api/ksmc-client.api`).
- Dépendance : **Gson**, déjà utilisée par `ksmc-wire` et fournie par Spigot, BungeeCord et Velocity. Pas de nouvelle
  dépendance. Les réponses sont des `JsonObject` : les ressources ont la forme Kubernetes (`metadata`, `spec`, `status`) et
  leur schéma évolue par ajout ; des classes typées pour chaque ressource doubleraient les modèles de `ksmc-api` (Java 21,
  fabric8) sans apport net. Des méthodes utilitaires lisent les champs courants (`KsmcJson`).

## Transport

- Java 11+ : `java.net.http.HttpClient` (PATCH, WebSocket). La classe est compilée à part en `--release 11` dans le même JAR
  et chargée seulement si `java.net.http` existe.
- Java 8 à 10 : `HttpURLConnection`. Elle refuse `PATCH` : la méthode est posée par réflexion (possible avant Java 16, où
  ce transport n'est de toute façon plus utilisé). WebSocket indisponible : `UnsupportedOperationException` explicite ; les
  événements passent par SSE, la console par `logs` + `command`.
- Choix forçable (`KsmcClient.Builder.transport`) pour les tests.

## Session

- Jeton d'API (`ksmc_...`) ou jeton d'accès fourni : envoyé tel quel.
- Nom et mot de passe : connexion à la première requête ; sur 401, `POST /auth/refresh`, puis nouvelle connexion si le
  renouvellement échoue ; une seule tentative par requête. `auth().changePassword` remplace la session (réponse de l'API).
- Thread-safe : un client partagé par tout un plugin.

## Couverture

- Chaque méthode qui appelle une opération porte l'annotation interne `@Op("GET /api/v1/...")`. Un test unitaire compare
  l'ensemble à `api/rest-v1.txt` : une opération ajoutée à l'API sans méthode du client fait échouer le build.
- Opérations du navigateur (`/auth/oidc/start`, `/auth/oidc/callback`) : le client donne l'URL (`auth().oidcStartUrl()`),
  la session s'ouvre avec `auth().oidcSession(cookie)`.
- Routes propres aux modules (`/api/v1/modules/{id}/...`) et tout appel non prévu : `client.request(method, path, query, body)`.

## Tests

- Unitaires contre un petit serveur HTTP local (`com.sun.net.httpserver`, fourni par le JDK) : session et renouvellement,
  erreurs, pagination, envois de fichiers, SSE avec reprise, PATCH sur les deux transports.
- e2e (`KsmcClientE2eTest`, partie `procedures`) : le client contre un vrai controller dans kind.

## Choix notés en cours de route

- Fichiers et archives des templates : l'API les désigne par le **chemin de stockage** (`lobby/default`, avec des `/`), pas
  par le nom de la ressource. Le client garde ces `/` et encode chaque segment.
- Réponses en tableau (`modules/{id}/cli`, `software/{name}/uploads`, `ui/modules`) rendues en `List<JsonObject>`, comme
  les listes `items` ; les réponses composées (sauvegardes et opération en cours, rôles) restent des `JsonObject`.
- Vérifié sous un vrai Java 8 (image `ksmc-runtime:e2e-java8-jdk`) : transport HttpURLConnection, PATCH, SSE, message
  explicite pour la console.
