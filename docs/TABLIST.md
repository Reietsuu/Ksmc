# Liste des joueurs (Tab)

Le module intégré `tablist` personnalise la liste affichée par la touche Tab : textes au-dessus et en dessous, préfixes des groupes, rangs les
plus hauts en premier. Les proxies font l'affichage : rien à installer sur les serveurs, et toutes les versions sont couvertes.

## Activer

```bash
helm upgrade ksmc deploy/helm/ksmc -n ksmc --reset-then-reuse-values --set builtinModules.tablist.enabled=true
```

Les proxies démarrés avant la mise à jour vers cette version doivent être redémarrés une fois.

## Régler

```yaml
builtinModules:
  tablist:
    enabled: true
    config:
      header: ["", "&b&lMon réseau", "&7{online}&8/&7{max} &7joueurs", ""]   # une entrée par ligne
      footer: ["", "&7Serveur &f{server} &8| &7Ping &f{ping} ms", ""]
      playerFormat: "{prefix}{player}{suffix}"   # "" : garder les noms donnés par le serveur
      sortByGroup: true
      refreshSeconds: 2                          # de 1 à 60
```

Les changements s'appliquent en quelques secondes, sans redémarrage. `header: []` et `footer: []` laissent les textes des serveurs.

| Repère | Valeur |
|---|---|
| `{player}` `{prefix}` `{suffix}` | nom du joueur, préfixe et suffixe de son groupe (module [`permissions`](PERMISSIONS.md)) |
| `{online}` `{max}` | joueurs et places du réseau, comme dans la liste des serveurs |
| `{online:bedwars}` | joueurs de la task `bedwars` |
| `{server}` `{task}` `{serverOnline}` `{serverMax}` | serveur du joueur, sa task, ses joueurs et ses places |
| `{proxy}` `{ping}` | proxy du joueur, latence en millisecondes |

`playerFormat` accepte `{player}`, `{prefix}` et `{suffix}`.

## Selon le proxy et le client

| | Velocity | BungeeCord / Waterfall |
|---|---|---|
| Textes | oui (clients 1.8 et plus) | oui (clients 1.8 et plus) |
| Préfixes et suffixes | oui (clients 1.8 et plus) | non |
| Tri par groupe | clients 1.21.2 et plus | non |

La liste montre les joueurs du même serveur, comme Minecraft. Si un autre plugin gère déjà la liste, n'utilisez que l'un des deux.
