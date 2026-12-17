# Liste des joueurs (Tab) et tableau des scores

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
      otherServersFormat: "{prefix}{player}{suffix} &8{server}"   # "" (par défaut) : seulement le serveur du joueur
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

`playerFormat` accepte `{player}`, `{prefix}` et `{suffix}`. `otherServersFormat` accepte aussi `{server}` et `{task}`.

## Joueurs de tout le réseau

Avec `otherServersFormat`, la liste montre aussi les joueurs des autres serveurs, sur Velocity.

- Minecraft affiche 80 lignes au plus : les joueurs du même serveur d'abord, puis les groupes les plus hauts.
- Les joueurs entrés par un autre proxy ont un skin par défaut.
- **Joueurs invisibles** : un plugin de vanish ne cache un joueur que sur son serveur. Pour le cacher aussi aux autres, donner la permission
  `ksmc.tablist.hidden` avec le module [`permissions`](PERMISSIONS.md). `*` ne suffit pas, pour que les administrateurs restent visibles.

## Tableau des scores

```yaml
      sidebarTitle: "&b&lMon réseau"
      sidebar: ["&7Serveur &f{server}", "&7En ligne &f{online}", "", "&bplay.exemple.fr"]   # [] (par défaut) : aucun tableau
      sidebarTasks: [lobby]                      # [] : toutes les tasks
```

- Affiché par les serveurs Bukkit, Spigot et Paper (1.8.8 et plus), pas par Folia, Fabric ni NeoForge. Serveurs à redémarrer une fois.
- 15 lignes au plus. Jusqu'à Minecraft 1.12, une ligne est coupée après environ 30 caractères, couleurs comprises.
- `{proxy}` et `{ping}` n'y sont pas disponibles.
- Il s'efface devant les autres plugins : un joueur qui a déjà un tableau garde le sien, et rien ne s'affiche si le tableau commun du serveur
  contient des équipes (`/team`, plugins de préfixes). Mettre les mini-jeux hors de `sidebarTasks` évite un affichage bref avant le leur.
- Les numéros à droite sont cachés sur Paper 1.20.4 et plus.

## Selon le proxy et le client

| | Velocity | BungeeCord / Waterfall |
|---|---|---|
| Textes | oui (clients 1.8 et plus) | oui (clients 1.8 et plus) |
| Préfixes et suffixes | oui (clients 1.8 et plus) | non |
| Joueurs des autres serveurs | oui (clients 1.8 et plus) | non |
| Tri par groupe | clients 1.21.2 et plus | non |

Si un autre plugin gère déjà la liste, n'utilisez que l'un des deux.
