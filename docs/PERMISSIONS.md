# Permissions des joueurs

Le module intégré `permissions` gère des groupes et des permissions valables sur tout le réseau, sans base de données ni plugin
à installer. Les bridges les appliquent sur **Velocity, BungeeCord/Waterfall et Spigot/Paper/Folia** (pas sur Fabric ni NeoForge).

## Activer

```bash
helm upgrade ksmc deploy/helm/ksmc -n ksmc --reuse-values --set builtinModules.permissions.enabled=true
```

Les services démarrés avant la mise à jour vers cette version doivent être redémarrés une fois pour recevoir la clé de
vérification. Ne pas utiliser en même temps qu'un autre plugin de permissions (LuckPerms…).

## Premiers pas

```bash
ksmc permissions set-group joueur 0 "&7" "" true      # groupe par défaut : tous les joueurs
ksmc permissions set-group modo 50 "&9[Modo] "
ksmc permissions add-parent modo joueur               # modo hérite de joueur
ksmc permissions grant-group modo "essentials.*"
ksmc permissions grant-group modo essentials.ban false   # refus explicite
ksmc permissions add Alice modo 30d                   # grade pour 30 jours (sans durée : permanent)
ksmc permissions check Alice essentials.kick          # explique la réponse
```

La même chose se fait dans le dashboard (menu **Permissions**) et par l'API, sous `/api/v1/modules/permissions/`.
`ksmc permissions --help` liste les commandes. Un changement s'applique en quelques secondes, sans reconnexion.

Un joueur se désigne par son nom s'il est passé sur le réseau récemment ou est déjà enregistré, sinon par son UUID.

## Quelle permission l'emporte ?

1. Les permissions propres au joueur.
2. Celles de ses groupes, **du plus prioritaire au moins prioritaire** (groupes hérités et par défaut compris, chacun avec sa
   propre priorité). Le premier qui se prononce décide.
3. Sinon, le serveur : opérateurs et défauts des plugins.

Dans un même groupe, la plus précise gagne (`essentials.ban` avant `essentials.*` avant `*`), puis celle limitée à la task,
puis le refus. Une permission peut être limitée à une task (argument `task`) et dans le temps (`30m`, `12h`, `30d`, `4w`).

## Qui peut les modifier ?

| Permission de l'API | Effet |
|---|---|
| `permissions.read` | voir groupes, joueurs et explications |
| `permissions.write` | tout modifier |

`permissions.write` permet de se donner `*` en jeu : à réserver aux administrateurs.

Un serveur de jeu, même compromis, ne peut pas modifier les permissions du réseau : chaque entrée est signée par le controller
(Secret `ksmc-signing-key`) et vérifiée par les bridges.

## Depuis un plugin

```java
Permissions p = Ksmc.get().permissions();              // API 1.2.0
String prefix = p.prefix(player.getUniqueId().toString());
List<String> groups = p.groups(player.getUniqueId().toString());
```

Pour vérifier un droit, garder `player.hasPermission(...)`. Les préfixes ne sont pas affichés d'eux-mêmes : c'est au plugin de chat
de les lire.

## Bon à savoir

- **Controller ou NATS arrêté** : les droits déjà reçus restent appliqués. Les données sont sur le volume du controller.
- **Désactiver le module** retire ses droits des serveurs et conserve les données. Le désactiver pendant que le controller est
  arrêté ne les retire pas : réactiver puis désactiver.
- Sur Spigot/Paper, les droits sont actifs à l'entrée en jeu : un plugin qui les vérifie plus tôt (place réservée à la
  connexion) ne les voit pas encore.
- Une permission « parente » déclarée par un plugin n'accorde pas ses enfants : accorder un joker ou chaque permission.
- Pas de pont Vault ni d'import LuckPerms/CloudPerms pour l'instant.
