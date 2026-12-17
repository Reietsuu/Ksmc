# observability Specification

## Purpose
Rendre l'état et la santé du cloud mesurables et alertables avec Prometheus, Grafana et les
logs standards de Kubernetes.

## Requirements

### Requirement: Métriques du controller
Le controller SHALL exposer sur `/metrics` (format Prometheus) : services par task et phase, joueurs en ligne par task,
durée de démarrage des services, nombre et durée des réconciliations, erreurs, état des modules et requêtes API.

#### Scenario: Scrape
- **WHEN** Prometheus interroge `/metrics` du controller
- **THEN** la métrique `ksmc_services{task="lobby",phase="Running"}` est présente avec la bonne valeur

### Requirement: Métriques des services
Chaque service SHALL exposer sur le port 8090 `/metrics` : joueurs, TPS (si bridge), mémoire et GC JVM, uptime.

#### Scenario: TPS d'un serveur Paper
- **WHEN** un service Paper avec bridge tourne
- **THEN** `ksmc_service_tps` est exposé pour ce service

### Requirement: Intégration Prometheus Operator et Grafana
Le chart SHALL pouvoir créer `ServiceMonitor`, `PodMonitor`, `PrometheusRule` (alertes : task dégradée, service en crash, controller indisponible) et un ConfigMap de tableau de bord Grafana.

#### Scenario: Activation
- **WHEN** `metrics.serviceMonitor.enabled=true`
- **THEN** les objets ServiceMonitor et PodMonitor sont créés avec les bons sélecteurs

### Requirement: Logs
Le controller SHALL écrire des logs texte ou JSON (choix par configuration) avec le nom de la ressource concernée, et son niveau SHALL être modifiable à l'exécution via l'API par un administrateur.

#### Scenario: Debug à chaud
- **WHEN** un admin passe le niveau à `DEBUG` via l'API
- **THEN** les logs DEBUG apparaissent sans redémarrage

### Requirement: Métriques de modules
Les modules SHALL pouvoir enregistrer des métriques qui apparaissent sur `/metrics` préfixées `ksmc_module_<id>_`.

#### Scenario: Compteur de module
- **WHEN** le module `hello` incrémente son compteur `greetings`
- **THEN** `ksmc_module_hello_greetings_total` augmente

### Requirement: Métriques de plugins sur les services
Le `/metrics` d'un service SHALL exposer les métriques déclarées par ses plugins sous le nom
`ksmc_plugin_<plugin>_<nom>` (`_total` pour un compteur, `_seconds_count`/`_seconds_sum` pour un timer), avec les
étiquettes du service et celles du plugin, dans les 10 s suivant leur mise à jour. Un service SHALL exposer au plus
1000 séries de plugins ; au-delà, les séries supplémentaires SHALL être ignorées et la métrique
`ksmc_service_plugin_series_dropped` SHALL compter les séries écartées.

#### Scenario: Compteur visible dans Prometheus
- **WHEN** le plugin `bedwars` de `bedwars-1` a incrémenté `games` 3 fois
- **THEN** `/metrics` de `bedwars-1` contient `ksmc_plugin_bedwars_games_total` à 3

#### Scenario: Trop de séries
- **WHEN** un plugin crée 1500 séries distinctes
- **THEN** 1000 sont exposées et `ksmc_service_plugin_series_dropped` vaut 500

### Requirement: Traçage OpenTelemetry
Le controller SHALL pouvoir envoyer en OTLP un span par réconciliation et un span serveur par requête de l'API, désactivés par défaut.
Un span de requête SHALL reprendre le contexte W3C `traceparent` de l'appelant, et un échec SHALL marquer le span en erreur.

#### Scenario: Requête tracée
- **WHEN** le traçage est activé et un client appelle `GET /api/v1/tasks/lobby` avec un en-tête `traceparent`
- **THEN** un span `GET /api/v1/tasks/{name}` est envoyé dans la trace de l'appelant, avec le code de retour

#### Scenario: Réconciliation en échec
- **WHEN** une réconciliation lève une exception
- **THEN** son span est en erreur et contient l'exception
