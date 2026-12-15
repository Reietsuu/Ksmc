# Design

## Context

Le calcul des droits et leur copie locale existent déjà dans `ksmc-bridge-common` (p19). Il reste à répondre aux API de permissions des
serveurs moddés, et Minecraft seul ne connaît que des niveaux d'opérateur.

## Decisions

1. **Fabric : deux API, deux écouteurs.** L'officielle et celle de LuckPerms ne se relaient pas ; chaque mod utilise l'une ou l'autre.
   Chacune est branchée seulement si elle est présente (classe séparée, chargée après vérification). Identifiant `mod:a/b` → `mod.a.b`.
2. **Dépendance `me.lucko:fabric-permissions-api`** : MIT, Maven Central, `compileOnly`, donc absente du jar. Écarté : la réflexion sur une
   interface d'événement (proxy dynamique), plus fragile pour le même résultat.
3. **NeoForge : gestionnaire choisi d'office**, en mémoire, seulement si la configuration garde celui par défaut. Un autre gestionnaire
   configuré (LuckPerms) est respecté. Sans réponse du réseau, ou pour une permission non booléenne : réponse par défaut du mod.
4. **Commandes de base.** La condition des commandes racines est remplacée au démarrage et après chaque `/reload`. Un refus s'applique à
   toute commande ; un accord ne remplace qu'une condition « niveau d'opérateur » (`PermissionProviderCheck`), jamais la condition propre
   à un mod. Un alias suit sa commande (`/tp` → `minecraft.command.teleport`), comme sur Bukkit. Le champ de Brigadier est final et n'a
   pas d'accès officiel : réflexion ; en cas d'échec, avertissement et serveur intact.
5. **Qui est vérifié : le joueur qui a tapé la commande.** `/execute as Admin run …` change l'entité de la commande, pas son auteur. Minecraft
   vérifie ses propres commandes avant ce changement, mais un mod peut vérifier un droit pendant l'exécution : se fier à l'entité lui
   montrerait les droits d'un autre joueur. L'auteur est le joueur dont la `CommandSource` est celle de la commande ;
   sinon (console, panneau, bloc de commande) le réseau ne se prononce pas.
6. **Import : fusion et compte rendu.** Le fichier est converti en entier avant la première écriture. Rien n'est supprimé, et l'import peut
   être répété. Un droit au contexte sans équivalent est ignoré, jamais élargi. Le groupe `default` devient le groupe par défaut : ses
   membres ne sont pas enregistrés un par un. Le contexte `server` devient une task, signalé dans le compte rendu.
7. **Fichier envoyé par la CLI** : `CliCommand.Argument.file`, nouveau champ du descripteur (constructeur existant conservé). Une CLI plus
   ancienne enverrait le nom du fichier en paramètre et recevrait une erreur claire. Corps remis à un module : 16 Mio au plus (1 avant).

## Risks / Trade-offs

- **Nouvelle version de Minecraft** qui changerait Brigadier ou `CommandSourceStack` → avertissement, commandes de base non gérées, le reste
  fonctionne.
- **Format LuckPerms** : établi d'après le code source de LuckPerms 5 ; à confirmer avec un vrai export.
