# Panneaux et PNJ de connexion

Le module intégré `signs` transforme des panneaux et des personnages du lobby en portes vers les services : chacun montre un service ouvert, son
nombre de joueurs et son état, et y envoie le joueur qui clique. Sur Spigot, Paper et Folia.

## Activer

```bash
helm upgrade ksmc deploy/helm/ksmc -n ksmc --reuse-values --set builtinModules.signs.enabled=true
```

Les services démarrés avant la mise à jour vers cette version doivent être redémarrés une fois.

## Créer un panneau

1. Poser les panneaux dans le monde du lobby et **enregistrer ce monde dans son template** : Ksmc écrit sur les panneaux, il ne
   pose pas les blocs.
2. En jeu, regarder un panneau et lancer `/cloudsign create bedwars` (permission `ksmc.command.sign`, opérateurs par défaut).

Le panneau vaut pour **toute la task** du lobby : il fonctionne sur toutes ses copies, présentes et futures. Plusieurs panneaux vers
la même task montrent chacun un service différent. `/cloudsign remove` le retire ; tant qu'il existe, on ne peut pas le casser.

Sans être en jeu :

```bash
ksmc signs create lobby bedwars world 12 65 -4   # task du lobby, task affichée, monde, x y z
ksmc signs list
ksmc signs delete <id>
```

La liste est aussi dans le dashboard (menu **Panneaux**).

## Créer un PNJ

Se placer là où il doit se tenir, regarder dans la direction voulue et lancer `/cloudnpc create bedwars` (permission `ksmc.command.npc`,
opérateurs par défaut). Comme un panneau, il vaut pour toute la task du lobby. `/cloudnpc remove` retire le plus proche.

- Un clic envoie sur le serveur le plus rempli qui a encore de la place.
- Villageois par défaut ; autre créature en dernier argument : `/cloudnpc create bedwars iron_golem`. Depuis Minecraft 1.21.9, `mannequin` a
  l'apparence d'un joueur. Pas de skin personnalisé.
- Avant Minecraft 1.9, c'est toujours un porte-armure.
- Il n'est pas enregistré dans le monde : rien à mettre dans le template.

```bash
ksmc signs npc-create lobby bedwars world 12.5 65 -3.5 180 iron_golem   # x y z, puis direction et créature (facultatives)
ksmc signs npcs
ksmc signs npc-delete <id>
```

## Ce qui s'affiche

- Les services qu'on peut rejoindre d'abord. Un panneau garde son service tant qu'il est proposé.
- Jamais le service où se trouve le joueur, ni un service préparé, ni un service dont l'état est masqué (`INGAME` par défaut : un
  plugin de jeu l'annonce avec `Ksmc.get().state()`, voir [MODULES.md](MODULES.md)).
- Un service plein est affiché ; le clic met en [file d'attente](QUEUE.md) si ce module est actif, sinon il est refusé.
- Un service en démarrage ou en maintenance est affiché, mais le clic est refusé (sauf maintenance avec
  `ksmc.maintenance.bypass`).

## Textes

```yaml
builtinModules:
  signs:
    enabled: true
    config:
      hiddenStates: [INGAME, ENDING]
      npcText: "&a&l{task} &7({online} joueurs)"   # au-dessus des PNJ ; aussi {services}
      ingame: true              # false : /cloudsign et /cloudnpc désactivés, gestion par l'API et la CLI seulement
      layouts:                  # 4 lignes au plus ; une situation absente garde le texte par défaut
        online: ["&1{name}", "&2&lOuvert", "&0{online}/{max}", "&8{state}"]
        searching: ["&1{task}", "&7Recherche...", "", ""]
```

Situations : `online`, `full`, `starting`, `maintenance`, `searching` (aucun service). Variables : `{name}`, `{task}`, `{online}`,
`{max}`, `{state}`, `{motd}`. Les changements s'appliquent sans redémarrage.

## Si le clic ne fait rien

- Mettre `spawn-protection=0` dans `server.properties` du lobby : sinon le serveur ignore les clics des non-opérateurs près du
  point d'apparition dès qu'un opérateur existe.
- Le joueur doit être passé par un proxy du réseau.

## Droits

`signs.read` et `signs.write` pour l'API, la CLI et le dashboard. En jeu, la permission est vérifiée par le serveur : un serveur
compromis pourrait donc ajouter ou retirer des panneaux (au pire, envoyer des joueurs vers une autre task). `ingame: false` ferme
cette voie.
