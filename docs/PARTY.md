# Groupes d'amis

Le module intégré `party` permet aux joueurs de former un groupe sur tout le réseau : quand le chef rejoint un serveur de jeu, les autres le
suivent.

## Activer

```bash
helm upgrade ksmc deploy/helm/ksmc -n ksmc --reset-then-reuse-values --set builtinModules.party.enabled=true
```

Les proxies démarrés avant la mise à jour vers cette version doivent être redémarrés une fois.

## Commandes des joueurs

| Commande | Effet |
|---|---|
| `/party invite <joueur>` | inviter un joueur en ligne (invitation valable 1 minute) |
| `/party accept [joueur]` | accepter une invitation |
| `/party list` | voir le groupe |
| `/party kick <joueur>` | retirer un membre (chef seulement) |
| `/party leave` | quitter ; le plus ancien membre devient chef |

`ksmc party list` montre les groupes en cours (permission `party.read`).

## Régler

```yaml
builtinModules:
  party:
    enabled: true
    config:
      maxSize: 8
      followToLobby: false   # true : les membres suivent aussi le chef quand il revient au lobby
      offlineSeconds: 120    # un membre déconnecté plus longtemps sort du groupe
```

Avec la [file d'attente](QUEUE.md), le chef attend un serveur qui a une place pour chaque membre. Sans elle, un serveur presque plein peut
refuser une partie du groupe.
