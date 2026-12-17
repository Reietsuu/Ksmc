# Permissions des joueurs

Le module intégré `permissions` gère des groupes et des permissions valables sur tout le réseau, sans base de données ni plugin
à installer. Les bridges les appliquent sur **Velocity, BungeeCord/Waterfall, Spigot/Paper/Folia, Fabric et NeoForge**.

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

## Fabric et NeoForge

- **Mods** : une permission porte le nom que le mod lui donne, par exemple `monmod.home`. Sur Fabric, les mods utilisant l'API officielle
  (`monmod:home/set` devient `monmod.home.set`) et ceux utilisant `fabric-permissions-api` sont pris en charge.
- **Commandes de Minecraft** : `minecraft.command.<nom>`, par exemple `minecraft.command.kick`. Un alias suit sa commande : `/tp` dépend
  de `minecraft.command.teleport`. Les sélecteurs (`@a`) et quelques sous-commandes restent réservés aux opérateurs.
- **Commande d'un mod** : `minecraft.command.<nom>` s'applique aussi si elle est ouverte à tous ou réservée aux opérateurs. Si le mod a sa
  propre condition, lui seul décide.
- **NeoForge** : le gestionnaire `ksmc:network` est choisi d'office. Si `permissionHandler` désigne un autre gestionnaire dans la
  configuration du serveur, il est gardé et les permissions des mods ne viennent pas de Ksmc.

## Venir de LuckPerms

> **Expérimental** : pas encore essayé avec un export venant d'un vrai serveur. Commencer par l'aperçu (étape 2) et sauvegarder les données.

1. Sur un serveur avec LuckPerms : `/lp export sauvegarde`, puis récupérer `sauvegarde.json.gz` dans le dossier de LuckPerms.
2. Voir ce qui serait importé, sans rien écrire : `ksmc permissions import-luckperms sauvegarde.json.gz true`
3. Importer : `ksmc permissions import-luckperms sauvegarde.json.gz`
4. Retirer LuckPerms des serveurs et des proxies.

Le dashboard le propose aussi (**Permissions → Importer depuis LuckPerms**). Fichier de 16 Mio au plus une fois décompressé.

L'import **ajoute ou met à jour**, il ne supprime rien. Le compte rendu liste ce qui est ignoré faute d'équivalent : droits limités à un
monde, préfixes propres à un joueur, métadonnées, expressions régulières, parcours de promotion (tracks). Deux différences à vérifier :

- un droit limité à un serveur LuckPerms est limité à la **task** du même nom ;
- entre groupes, seule la priorité compte : un groupe hérité plus prioritaire l'emporte sur celui qui en hérite (signalé).

## Venir de CloudNet (CloudPerms)

> **Expérimental** : écrit d'après le code de CloudNet 3.4.5 et 4.0.0-RC10, pas encore essayé avec les données d'un vrai réseau.

1. **Groupes** : `ksmc permissions import-cloudperms permissions.json true` pour l'aperçu, puis sans `true`. Le fichier est dans le dossier
   `local/` de CloudNet.
2. **Joueurs** : exporter en JSON la table `cloudnet_permission_users` de la base de CloudNet avec l'outil de cette base, puis importer ce
   fichier de la même façon. Un tableau, un joueur par ligne ou la colonne `Document` telle quelle conviennent.

Le dashboard le propose aussi. Comme pour LuckPerms, rien n'est supprimé et le compte rendu liste ce qui est ignoré (`color`, `display`). Les
mots de passe du fichier ne sont pas lus ; supprimer l'export après l'import. À vérifier :

- les permissions propres à un groupe CloudNet valent pour la **task** du même nom ;
- le groupe par défaut vaut pour tous les joueurs, alors que CloudNet le réserve à ceux qui n'ont pas de groupe ;
- une `potency` négative devient une interdiction, et c'est l'entrée la plus précise qui l'emporte, pas la plus forte `potency`.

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
- Avec le plugin Vault, les autres plugins du serveur voient les groupes, préfixes et suffixes du réseau, en lecture seule : leurs commandes
  pour changer un groupe restent sans effet.
