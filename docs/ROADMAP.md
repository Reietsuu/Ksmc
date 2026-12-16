# Feuille de route

La v0.1 couvre le cœur d'un cloud Minecraft sur Kubernetes (voir le [README](../README.md)). Les pistes suivantes
sont prévues ou ouvertes aux contributions ; la plupart s'appuient sur les points d'extension existants (SPI de
`ksmc-api`, modules, messagerie) plutôt que sur des changements du cœur.

## Fonctionnalités de jeu (modules)

| Piste | Idée | Point d'extension |
|---|---|---|
| Permissions, suite | Pont Vault, import CloudPerms (base : [module `permissions`](PERMISSIONS.md)) | bridges, module |
| Panneaux, suite | PNJ, blocs colorés (base : [module `signs`](SIGNS.md)) | bridge Bukkit, module |
| Affichage, suite | Joueurs de tout le réseau dans la liste, tableau des scores, intégration LabyMod (base : [module `tablist`](TABLIST.md)) | module, bridges |
| Sanctions, suite | Signalements entre joueurs, avertissements, hiérarchie des modérateurs (base : [module `sanctions`](SANCTIONS.md)) | module, bridges |
| File d'attente, suite | File à l'entrée du réseau, groupes d'amis, page du dashboard (base : [module `queue`](QUEUE.md)) | module, bridge proxy |

## Plateforme

| Piste | Idée | Point d'extension |
|---|---|---|
| OIDC / SSO | Connexion au dashboard et à l'API par un fournisseur d'identité | `ApiAuthenticator` |
| Stockage S3, suite | Template Store et artefacts directement sur S3 (base : [copie des sauvegardes](USAGE.md#copie-des-sauvegardes-hors-du-cluster)) | `ArtifactStorage` |
| Multi-cluster | Plusieurs clusters pour un même réseau (proxies et serveurs répartis) | messagerie NATS (leaf nodes), registre |
| Controllers actifs en parallèle | Répartir API et réconciliations entre réplicas (aujourd'hui : [un actif, des remplaçants](HA.md)) | état partagé, JOSDK |
| Images natives | Controller et CLI compilés avec GraalVM (démarrage rapide, mémoire réduite) | build |
| Comptes NATS séparés | Services et controller dans des comptes NATS distincts, pour empêcher aussi les messages relayés par JetStream (voir [MESSAGING.md](MESSAGING.md#sécurité)) | controller + chart |
| Traçage distribué | OpenTelemetry pour les réconciliations et l'API | observabilité |
| Sauvegardes avancées | Snapshots de volumes CSI, archives incrémentales ([sauvegardes actuelles](USAGE.md#sauvegardes)) | `ArtifactStorage`, controller |
| Autres logiciels | Purpur, Pufferfish, Sponge, Geyser/Floodgate | `SoftwareResolver` |
| Autoscaling avancé | Stratégies prédictives, métriques externes (KEDA) | `ScalingStrategy` |

## Qualité

- Tests de charge (centaines de services, milliers de joueurs bots).
- Montée de version testée entre toutes les versions mineures (aujourd'hui : version précédente → courante).
- Traductions du dashboard et de la CLI (anglais).

Les idées et retours sont bienvenus dans les issues GitHub.
