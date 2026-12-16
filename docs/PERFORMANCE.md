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

## Dimensionner

- **Controller** : la limite de mémoire par défaut du chart (768 Mio) suffit à cette taille.
- **NATS** : sa mémoire dépend surtout du nombre de services, chacun suivant plusieurs buckets. Compter environ 1 Go pour 200 services, et ne pas
  fixer de limite plus basse sans l'avoir mesurée.
