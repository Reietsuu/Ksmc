# Feuille de route

Dernière version publiée : **v1.2.0**. Ce document dit ce qui est prévu, dans quelle version, et à quoi on saura que c'est fini.

| Version | Objectif | État |
|---|---|---|
| [v1.0.0](#v100--version-stable) | Garantir la stabilité | essais sur la v1.1.0 |
| [v1.1.0](#v110--réseaux-répartis) | Répartir le travail et le réseau | publiée |
| [v1.2.0](#v120--retour-au-lobby) | Revenir au lobby en jeu | publiée |
| [Après la v1.0](#après-la-v10) | Chantiers lourds | idées |

Il n'y a pas de date : une version sort quand ses objectifs sont atteints. L'ordre et le contenu peuvent changer selon les retours.
Un correctif urgent (sécurité, panne) sort tout de suite, dans une version `0.x.y`.

## v1.0.0 — Version stable

Aucune grande nouveauté : cette version fige ce qui existe.

Dernière version candidate : **v1.0.0-rc.4** (2026-12-18). Le propriétaire a choisi de mener les essais réels sur la
**v1.1.0** (2026-12-20), qui contient tout ce que la série 1.0 fige : les objectifs ci-dessous restants s'y vérifient, et
leurs correctifs sortent en `1.1.x`.

- [ ] **Imports validés** avec un vrai export LuckPerms et de vraies données CloudNet, donc plus « expérimentaux ».
- [x] **Ressources Kubernetes en `ksmc.io/v1`** ; `v1alpha1`, même schéma, reste acceptée mais dépréciée.
- [x] **API REST, API des modules et des plugins figées** : plus de rupture avant une v2 ([règles](COMPATIBILITY.md)).
- [ ] **Essais réels terminés** : client Java récent, client Bedrock, connexion unique dans un navigateur, sauvegarde vers un vrai
  compte S3.
- [x] **Mise à jour documentée et testée** depuis la dernière v0.x ([guide](INSTALL.md#de-la-v0x-à-la-v10)) : la CI essaie la
  mise à jour depuis le dernier correctif de chaque version mineure.
- [x] **Répartiteur Ksmc devant les proxies** (demandé) : chaque joueur va au proxy le moins rempli, jamais à un proxy qui s'arrête
  ([réglages](USAGE.md#répartiteur-ksmc-devant-les-proxies)).

**Terminé quand** : un vrai réseau a tourné un mois sur la v1.1.0 (ou un correctif 1.1.x) sans bug bloquant.

## v1.1.0 — Réseaux répartis

Demandé par le propriétaire. Publiée le 2026-12-20, avant la v1.0.0 finale, à la demande du propriétaire.

- [x] **Controllers actifs en parallèle** : des workers se partagent les réconciliations avec le controller actif
  ([réglages](HA.md#controllers-actifs-en-parallèle)).
- [x] **Multi-cluster** : plusieurs clusters Kubernetes pour un même réseau ([installation](MULTICLUSTER.md)).
- [x] **Répartiteur sans load balancer et anti-DDoS** : `gateway.hostPort` (bare metal, k3s : adresse des joueurs conservée) et
  `gateway.shield` (TCPShield ou plages au choix), activables séparément ([réglages](USAGE.md#répartiteur-ksmc-devant-les-proxies)).
- [x] **Son propre Spigot ou un fork** : JAR compilé chez soi envoyé au controller (`upload`) ou fork construit depuis son
  dépôt git (`git`) ([réglages](USAGE.md#son-propre-spigot-ou-un-fork)).
- [x] **Client Java de l'API REST** (demandé) : bibliothèque `ksmc-client` (Java 8+, toutes les opérations de `/api/v1`,
  session renouvelée seule, flux d'événements) ([guide](API.md#client-java)).

**Terminé quand** : l'essai de charge passe avec des workers, et un réseau sur deux clusters kind accueille un joueur passé de l'un à l'autre.

## v1.2.0 — Retour au lobby

Demandé par le propriétaire. Publiée le 2026-12-21.

- [x] **Commande `/hub`** (alias `/lobby` et `/l`) sur Velocity, BungeeCord et Waterfall ([réglages](USAGE.md#lobbies-et-fallback)).

## Après la v1.0

Idées non planifiées, ouvertes aux contributions.

| Piste | Idée | Point d'extension |
|---|---|---|
| Autoscaling prédictif | Démarrer les serveurs avant l'affluence habituelle | `ScalingStrategy` |
| Images natives | Controller et CLI compilés avec GraalVM (démarrage rapide, moins de mémoire) | build |
| LabyMod | Affichage propre à ce client | module, bridges |

## Versions publiées

| Version | Date | Apports principaux |
|---|---|---|
| v1.2.0 | 2026-12-21 | Commande `/hub` (`/lobby`, `/l`) pour revenir au lobby |
| v1.1.0 | 2026-12-20 | Controllers en parallèle, multi-cluster, répartiteur sans load balancer et anti-DDoS, son propre Spigot ou fork, client Java de l'API REST, API figées en `ksmc.io/v1` |
| v0.12.0 | 2026-12-17 | Plusieurs proxies Bedrock, Sponge, KEDA, traçage OpenTelemetry, snapshots CSI, stockage S3 |
| v0.11.0 | 2026-12-17 | Liste Tab et tableau des scores du réseau, blocs colorés, skin des PNJ, import CloudPerms |
| v0.10.0 | 2026-12-17 | Mise à jour directe depuis toute version, sauvegardes incrémentales, registre des joueurs signé |
| v0.9.1 | 2026-12-17 | Connexion `admin` : NATS externe sans authentification, mot de passe perdu |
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
