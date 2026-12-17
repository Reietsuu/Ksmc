# Feuille de route

Dernière version publiée : **v0.9.0**. Ce document dit ce qui est prévu, dans quelle version, et à quoi on saura que c'est fini.

| Version | Objectif | État |
|---|---|---|
| [v0.9.1](#v091--connexion-admin) | Ne plus rester bloqué hors du compte `admin` | en cours |
| [v0.10.0](#v0100--exploitation-sereine) | Mettre à jour et sauvegarder sans crainte | prévue |
| [v0.11.0](#v0110--expérience-de-jeu) | Enrichir ce que voient les joueurs | prévue |
| [v0.12.0](#v0120--plus-grands-réseaux) | Tenir et surveiller de plus grands réseaux | prévue |
| [v1.0.0](#v100--version-stable) | Garantir la stabilité | prévue |
| [Après la v1.0](#après-la-v10) | Chantiers lourds | idées |

Il n'y a pas de date : une version sort quand ses objectifs sont atteints. L'ordre et le contenu peuvent changer selon les retours.
Un correctif urgent (sécurité, panne) sort tout de suite, dans une version `0.x.y`.

## v0.9.1 — Connexion admin

- [ ] Compte `admin` bien créé avec un NATS externe sans authentification.
- [ ] Procédure documentée pour retrouver l'accès quand le mot de passe `admin` est perdu.

**Terminé quand** : la CI couvre le premier cas et la procédure a été essayée sur un vrai cluster.

## v0.10.0 — Exploitation sereine

- [ ] **Mises à jour** : montée de version testée depuis plusieurs versions mineures (aujourd'hui : la précédente seulement).
- [x] **Sauvegardes incrémentales** : ne copier que ce qui a changé ([sauvegardes actuelles](USAGE.md#sauvegardes)).
- [ ] **Snapshots de volumes** (CSI), quand le stockage du cluster les permet.
- [ ] **Templates et artefacts directement sur S3**, sans volume partagé (base :
  [copie des sauvegardes](USAGE.md#copie-des-sauvegardes-hors-du-cluster)).
- [ ] **Registre des joueurs protégé** : dernière donnée encore falsifiable par un plugin malveillant
  ([limites connues](MESSAGING.md#sécurité)).

**Terminé quand** : la CI met à jour un réseau depuis chaque version prise en charge, et restaure une sauvegarde incrémentale.

## v0.11.0 — Expérience de jeu

- [ ] **Tablist** : joueurs de tout le réseau, tableau des scores ([module `tablist`](TABLIST.md)).
- [ ] **PNJ** avec skin de joueur ; blocs colorés derrière les panneaux ([module `signs`](SIGNS.md)).
- [ ] **Import CloudPerms** ; import LuckPerms validé avec un vrai export, donc plus « expérimental »
  ([module `permissions`](PERMISSIONS.md)).

**Terminé quand** : chaque nouveauté a été essayée en jeu avec un vrai client.

## v0.12.0 — Plus grands réseaux

- [ ] **Plusieurs proxies pour les joueurs Bedrock** (aujourd'hui : un seul par task).
- [ ] **Autoscaling sur des métriques externes** (KEDA).
- [ ] **Traçage** OpenTelemetry des réconciliations et de l'API.
- [ ] **Sponge** dans le catalogue des logiciels.

**Terminé quand** : l'[essai de charge](PERFORMANCE.md) passe avec plusieurs proxies Bedrock, sans ralentir par rapport à la v0.8.0.

## v1.0.0 — Version stable

Aucune grande nouveauté : cette version fige ce qui existe.

- [ ] **Ressources Kubernetes en `ksmc.io/v1`**, avec conversion automatique depuis `v1alpha1`.
- [ ] **API REST, API des modules et des plugins figées** : plus de rupture avant une v2.
- [ ] **Essais réels terminés** : client Java récent, client Bedrock, connexion unique dans un navigateur, sauvegarde vers un vrai
  compte S3.
- [ ] **Mise à jour documentée et testée** depuis la dernière v0.x.

**Terminé quand** : un vrai réseau a tourné un mois sur une version candidate sans bug bloquant.

## Après la v1.0

Idées non planifiées, ouvertes aux contributions.

| Piste | Idée | Point d'extension |
|---|---|---|
| Multi-cluster | Plusieurs clusters pour un même réseau | messagerie NATS (leaf nodes), registre |
| Controllers actifs en parallèle | Répartir le travail entre réplicas (aujourd'hui : [un actif, des remplaçants](HA.md)) | état partagé, JOSDK |
| Autoscaling prédictif | Démarrer les serveurs avant l'affluence habituelle | `ScalingStrategy` |
| Images natives | Controller et CLI compilés avec GraalVM (démarrage rapide, moins de mémoire) | build |
| LabyMod | Affichage propre à ce client | module, bridges |

## Versions publiées

| Version | Date | Apports principaux |
|---|---|---|
| v0.9.0 | 2026-12-17 | Événements et registre des services signés |
| v0.8.0 | 2026-12-16 | Sauvegardes S3, tablist, groupes d'amis, signalements, PNJ, Bedrock, connexion unique, anglais |
| v0.7.x | 2026-12-15 | Permissions sur Fabric et NeoForge, import LuckPerms |
| v0.6.x | 2026-12-15 | Sanctions, file d'attente |
| v0.5.0 | 2026-12-15 | Permissions des joueurs, panneaux de connexion |
| v0.4.0 | 2026-12-14 | Sauvegardes, haute disponibilité |
| v0.3.0 | 2026-12-14 | Droits NATS propres à chaque service |
| v0.2.0 | 2026-12-11 | Plusieurs proxies, surveillance des proxies, métriques des plugins |
| v0.1.0 | 2026-10-20 | Cœur : services, tasks, modules, autoscaling, API, CLI, dashboard |

Détails : [notes de version](https://github.com/Reietsuu/Ksmc/releases).

## Proposer une idée

Ouvrir une [issue](https://github.com/Reietsuu/Ksmc/issues). La plupart des ajouts passent par les points d'extension existants (SPI de
`ksmc-api`, modules, messagerie) plutôt que par le cœur : voir [ARCHITECTURE.md](ARCHITECTURE.md).
