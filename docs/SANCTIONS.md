# Sanctions et signalements

Le module intégré `sanctions` bannit un joueur, l'empêche d'écrire ou l'avertit sur **tout le réseau**, garde l'historique et transmet à
l'équipe les signalements des joueurs.

## Activer

```bash
helm upgrade ksmc deploy/helm/ksmc -n ksmc --reuse-values --set builtinModules.sanctions.enabled=true
```

Les services démarrés avant la mise à jour vers cette version doivent être redémarrés une fois, proxies compris.

## Utiliser

En jeu ou dans la console d'un proxy :

| Commande | Effet |
|---|---|
| `/ban <joueur> [durée] [motif]` | bannit et expulse aussitôt |
| `/unban <joueur>` | lève le bannissement |
| `/mute <joueur> [durée] [motif]` | bloque son chat et ses messages privés |
| `/unmute <joueur>` | lui rend la parole |
| `/warn <joueur> <motif>` | avertit le joueur ; compte pendant 30 jours |
| `/unwarn <joueur>` | retire son dernier avertissement |
| `/report <joueur> <motif>` | signale un joueur à l'équipe ; ouvert à tous |
| `/reports`, `/reports close <id>` | signalements à traiter ; en clore un |
| `/sanctions <joueur>` | ses 10 dernières sanctions |

Durées : `30m`, `12h`, `7d`, `2w`, `1d12h`. Sans durée ou avec `perm` : définitif. Permissions : `ksmc.command.ban`,
`ksmc.command.unban`, etc., à donner avec le module [`permissions`](PERMISSIONS.md) ou un plugin du proxy. La console les a toutes.
`ksmc.reports.notify` fait recevoir les signalements en jeu, sur n'importe quel proxy.

Depuis l'extérieur, la CLI (ou le menu **Sanctions** du dashboard) :

```bash
ksmc sanctions ban Bob 7d "triche"
ksmc sanctions unban Bob
ksmc sanctions mute Bob 1h "spam"
ksmc sanctions unmute Bob
ksmc sanctions warn Bob "insultes"
ksmc sanctions reports                 # signalements à traiter, avec leur auteur
ksmc sanctions close 1a2b3c4d
ksmc sanctions list Bob
```

Un joueur se désigne par son nom s'il a été vu depuis le démarrage du controller ou déjà sanctionné, sinon par son UUID. Une
nouvelle sanction du même type remplace la précédente, qui reste dans l'historique.

## Avertissements et sanctions automatiques

```yaml
warnDuration: 30d                      # durée pendant laquelle un avertissement compte
warnSteps:                             # vide par défaut : aucune sanction automatique
  - {warnings: 3, action: mute, duration: 1h}
  - {warnings: 5, action: ban, duration: 7d}
```

## Hiérarchie des modérateurs

En jeu, un modérateur ne peut ni sanctionner ni gracier un membre de l'équipe de rang égal ou supérieur au sien. Le rang est la priorité du
groupe dans le module [`permissions`](PERMISSIONS.md) ; les joueurs du groupe par défaut restent sanctionnables par tous les modérateurs. La
console, la CLI et le dashboard ne sont pas limités. Si vos modérateurs ont leurs droits par un autre plugin, sans groupe Ksmc, mettez
`hierarchy: false`.

## Où s'applique un mute

| Serveur | Chat | Commandes de message (`/msg`, `/me`…) |
|---|---|---|
| Spigot, Paper, Folia | oui | oui, liste réglable |
| NeoForge | oui | oui, liste réglable |
| Fabric | oui | `/me` et `/say` seulement |

Le blocage se fait sur le serveur : depuis Minecraft 1.19.1, un proxy qui retient un message signé déconnecte le joueur.

## Régler

```yaml
builtinModules:
  sanctions:
    enabled: true
    config:
      banMessage: "&cTu es banni.\n&7Motif : &f{reason}\n&7Fin : &f{end}\n&7Contester : discord.gg/exemple (réf. {id})"
      muteMessage: "&cTu ne peux pas écrire : {reason} (fin {end})"
      warnMessage: "&eAvertissement : &f{reason}"
      reportMessage: "&c[Signalement] &f{player} &7sur {server} : {reason}"
      hierarchy: true
      mutedCommands: [msg, tell, w, r, me]   # remplace la liste par défaut
      commands: true                         # false : pas de commandes sur les proxies
```

Les changements s'appliquent sans redémarrage.

## Bon à savoir

- Si le controller ou NATS s'arrête, les sanctions déjà reçues restent appliquées et se terminent à l'heure. En poser ou en lever une
  demande que le controller réponde. Un proxy démarré pendant la panne ne connaît aucune sanction avant d'avoir rejoint le cloud.
- Les commandes remplacent sur les proxies le `/ban` de Minecraft. Sur Velocity, un opérateur sans `ksmc.command.ban` garde celui du
  serveur ; sur BungeeCord, il est refusé. Un bannissement posé par la commande de Minecraft n'est pas repris par Ksmc.
- Avec `online-mode: false`, un joueur banni peut revenir sous un autre nom.
- Pas de bannissement par adresse IP.
- L'historique (motifs, auteurs, pseudos) est conservé sans limite dans `sanctions.jsonl`, et les signalements dans `reports.json`, dans le dossier du module : ce sont des
  données personnelles. Désactiver le module lève les sanctions sans effacer l'historique ; le réactiver les rétablit.

## Droits

`sanctions.read` et `sanctions.write` pour l'API, la CLI et le dashboard. En jeu, c'est le proxy qui vérifie la permission ; le module
n'accepte que les demandes des proxies, dont NATS garantit l'identité. Un serveur de jeu compromis ne peut pas sanctionner.
