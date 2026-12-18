# Performances et essai de charge

## Lancer l'essai

```bash
scripts/load-kind.sh                       # 200 serveurs, 4 proxies, 2000 joueurs ; environ 6 minutes
KSMC_LOAD_SERVERS=400 KSMC_LOAD_PLAYERS=5000 scripts/load-kind.sh
```

Il faut Docker, Java et 6 Go de mémoire libre. Le script crée son propre cluster kind et le supprime à la fin (`--keep` le garde).

Le controller, NATS et l'API Kubernetes sont réels, et chaque service a un vrai bridge Ksmc. Seuls les Pods sont simulés (avec
[kwok](https://kwok.sigs.k8s.io/)) : l'essai mesure Ksmc, **pas** Minecraft, ni les proxies, ni le temps de démarrage d'un serveur.

## Mesures

Un passage avant et un après correction, le 16 décembre 2026, sur une machine à 8 cœurs qui portait aussi les 204 bridges et les joueurs
simulés. Les valeurs varient d'un passage à l'autre : y lire un ordre de grandeur.

| 200 serveurs, 4 proxies, 2000 joueurs | Avant | Après |
|---|---|---|
| Connexion des 2000 joueurs | 155 s | 3,8 s |
| Connexion d'un joueur pendant cette arrivée (médiane) | 2500 ms | 43 ms |
| État d'un serveur vu par un proxy (médiane) | plus de 10 s | 23 ms |
| Liste des joueurs par l'API (médiane) | 1037 ms | 48 ms |
| Liste des services par l'API (médiane) | 106 ms | 109 ms |
| Remplacement de 40 Pods perdus d'un coup, hors démarrage de Minecraft | 2,2 s | 2,2 s |
| Controller avec les joueurs | 0,40 cœur, 464 Mio | 0,40 cœur, 470 Mio |
| NATS avec les joueurs | 0,95 cœur, 1111 Mio | 0,73 cœur, 661 Mio |

### v0.12.0 : proxies Bedrock

Le 17 décembre 2026, même machine, les deux passages l'un après l'autre. En v0.12.0, les 4 proxies acceptent les joueurs Bedrock
(`expose.bedrock` en NodePort : un Service UDP par proxy). La machine portait d'autres services : les écarts restent dans le bruit.

| 200 serveurs, 4 proxies, 2000 joueurs | v0.11.0 | v0.12.0, proxies Bedrock |
|---|---|---|
| Démarrage de tous les services | 22,4 s | 22,2 s |
| Connexion des 2000 joueurs | 3,6 s | 4,3 s |
| Connexion d'un joueur (médiane) | 45 ms | 51 ms |
| État d'un serveur vu par un proxy (médiane) | 45 ms | 65 ms |
| Liste des joueurs par l'API (médiane) | 66 ms | 74 ms |
| Liste des services par l'API (médiane) | 113 ms | 122 ms |
| Remplacement de 40 Pods perdus d'un coup | 7,2 s | 7,6 s |
| Controller avec les joueurs | 0,69 cœur, 443 Mio | 0,56 cœur, 462 Mio |
| NATS avec les joueurs | 0,88 cœur, 670 Mio | 0,91 cœur, 655 Mio |

### v1.1.0 : un worker

Le 18 décembre 2026, même machine, avec `KSMC_LOAD_WORKERS=1` : le controller actif et un worker se partagent les 200 serveurs. Sur un
cluster à un nœud, le worker prend les mêmes cœurs : l'essai vérifie que le partage ne casse rien, pas un gain de vitesse.

| 200 serveurs, 4 proxies, 2000 joueurs | v0.12.0 | v1.1.0, un worker |
|---|---|---|
| Démarrage de tous les services | 22,2 s | 25,9 s |
| Connexion des 2000 joueurs | 4,3 s | 4,4 s |
| Connexion d'un joueur (médiane) | 51 ms | 48 ms |
| État d'un serveur vu par un proxy (médiane) | 65 ms | 62 ms |
| Liste des joueurs par l'API (médiane) | 74 ms | 72 ms |
| Liste des services par l'API (médiane) | 122 ms | 121 ms |
| Remplacement de 40 Pods perdus d'un coup | 7,6 s | 8,2 s |
| Controller actif avec les joueurs | 0,56 cœur, 462 Mio | 0,45 cœur, 472 Mio |
| Worker avec les joueurs | — | 0,33 cœur, 397 Mio |
| NATS avec les joueurs | 0,91 cœur, 655 Mio | 1,01 cœur, 666 Mio |

Aucune erreur des bridges. Les workers apportent de la capacité quand ils tournent sur d'autres nœuds que le controller actif.

## Dimensionner

- **Controller** : la limite de mémoire par défaut du chart (768 Mio) suffit à cette taille.
- **NATS** : sa mémoire dépend surtout du nombre de services, chacun suivant plusieurs buckets. Compter environ 1 Go pour 200 services, et ne pas
  fixer de limite plus basse sans l'avoir mesurée.
