# Utiliser Ksmc

Toutes les ressources se gèrent avec `kubectl`, l'API REST ([API.md](API.md)), la CLI `ksmc` ([CLI.md](CLI.md)) et le
dashboard web ([DASHBOARD.md](DASHBOARD.md)).
Les exemples complets sont dans [`examples/`](../examples).

> ⚖️ **EULA Minecraft** : les serveurs ne démarrent que si l'opérateur accepte l'EULA
> (https://aka.ms/MinecraftEULA) à l'installation : `helm install … --set minecraft.acceptEula=true`.

## Tasks (`ServiceTask`, `mctask`)

Une task décrit une famille de services gérés ensemble, comme dans CloudNet. Ksmc maintient le bon nombre
de `CloudService`, nommés `<task>-<n>` (le plus petit numéro libre est réutilisé).

```yaml
apiVersion: ksmc.io/v1
kind: ServiceTask
metadata: {name: lobby}
spec:
  environment: server            # server | proxy
  software: {name: paper, version: latest}
  memoryMb: 1024
  minServiceCount: 2             # toujours au moins 2 services
  maxServiceCount: 5             # -1 = illimité
  groups: [plugins]              # groupes appliqués (en plus des groupes d'environnement)
  templates: [{name: lobby-default}]
  updateStrategy: {type: RollingUpdate, maxUnavailable: 1}
```

```bash
kubectl get mctask                          # ENV, SOFTWARE, VERSION, MIN, READY (prêts/total), PLAYERS
kubectl scale mctask lobby --replicas=3     # change minServiceCount
kubectl annotate mctask game ksmc.io/start-requests=2   # démarrer 2 services en plus (dans la limite de max)
kubectl patch mctask lobby --type merge -p '{"spec":{"maintenance":true}}'
kubectl patch mctask lobby --type merge -p '{"spec":{"enabled":false}}'   # arrête tous les services
kubectl describe mctask lobby               # événements : ServiceCreated, ServiceUpdated, Degraded...
```

Comportements :

- **Réduction** : les services arrêtés en premier sont ceux qui ne sont pas encore `Running`, puis ceux qui ont
  le moins de joueurs, puis le numéro le plus élevé.
- **Échecs** : un service dynamique `Failed` est supprimé puis remplacé. Après 5 échecs en moins de 10 minutes,
  la task passe en condition `Degraded=True` (avec la dernière raison) et les créations sont espacées
  (backoff jusqu'à 5 minutes). Un service qui atteint `Running` remet le compteur à zéro.
- **Arrêter un service précis** : `desiredState: Stopped` sur le `CloudService` ; un service dynamique est
  ensuite remplacé si le minimum l'exige.
- **Démarrages manuels** : `spec.extraServices` (ou l'annotation `ksmc.io/start-requests`) ajoute des services
  au-delà du minimum ; une demande qui dépasserait `maxServiceCount` est plafonnée (événement
  `MaxServiceCountReached`). Pour les retirer, diminuer `extraServices`.

### Services statiques

Avec `static: true`, chaque service garde son nom et un volume persistant `<service>-data` (taille
`storage.size`, défaut 2Gi). Un service statique qui s'arrête est redémarré sous le même nom ; réduire
le minimum l'**arrête** sans supprimer ni le service ni son volume, et l'augmenter le redémarre avec ses données.

### Sauvegardes

Pour un service statique, Ksmc archive les fichiers sans arrêter le serveur :

```yaml
spec:
  static: true
  backup:
    schedule: "0 3 * * *"        # cron Unix
    timeZone: Europe/Paris       # défaut UTC
    keep: 7                      # sauvegardes planifiées conservées par service (défaut 7)
    fullEvery: 7                 # une complète toutes les 7, les autres incrémentales (défaut 1 : toutes complètes)
    excludes: ["dynmap/", "plugins/*/cache/"]
```

Ajouter ou modifier `backup` ne redémarre aucun service. `logs/`, `cache/`, `libraries/` et `versions/` (à la racine)
ne sont jamais archivés : le serveur les recrée. Pendant l'archive, les écritures automatiques du monde sont suspendues
(`save-off`, `save-all flush`, puis `save-on`).

```bash
ksmc service backup list survival-1
ksmc service backup create survival-1                       # maintenant ; jamais supprimée automatiquement
ksmc service backup download survival-1 20261214-030000     # ZIP
ksmc service backup restore survival-1 20261214-030000      # le service redémarre avec ces fichiers
```

Le dashboard propose les mêmes actions sur la page du service. Créer, télécharger, restaurer et supprimer demandent la
permission `ksmc.service.backup` (incluse dans le rôle `operator`) ; l'archive contient les secrets présents dans les
fichiers de configuration.

- **Restaurer** remplace tous les fichiers du service, sauf les dossiers exclus. Ce qui a été joué depuis la
  sauvegarde est perdu : faites d'abord un `create` pour pouvoir revenir en arrière. Un service arrêté est restauré à
  son prochain démarrage.
- **Espace disque** : les archives vont sur le volume du controller (`storage.size` du chart, 10Gi par défaut).
  Prévoyez `keep` × la taille des services, ou bien moins avec des sauvegardes incrémentales.
- **Incrémentales** (`fullEvery` supérieur à 1) : seuls les fichiers modifiés depuis la dernière complète sont stockés, ici et dans la copie
  hors du cluster. Elles se téléchargent et se restaurent comme les autres. Une complète abîmée rend inutilisables celles qui en dépendent :
  évitez un `fullEvery` trop grand. Elle est gardée tant qu'une incrémentale en a besoin, même au-delà de `keep`. Les sauvegardes manuelles sont
  toujours complètes.
- **Autre panne** : ce volume est dans le même cluster que les données. Activez la [copie hors du cluster](#copie-des-sauvegardes-hors-du-cluster).
- **Suivi** : événements `BackupCompleted` et `BackupFailed` (`kubectl describe mcsvc survival-1`), métrique
  `ksmc_backups_total{result}`.
- Les sauvegardes d'un service supprimé restent disponibles par son nom.
- Après la mise à jour depuis une version sans sauvegardes, redémarrez les services statiques une fois.
- Une restauration en échec (`RestoreFailed`) est retentée à chaque démarrage. Pour y renoncer :
  `kubectl annotate mcsvc survival-1 ksmc.io/restore-backup-`.

### Snapshots de volume (CSI)

Si le stockage du cluster sait faire des snapshots (pilote CSI, CRD `VolumeSnapshot` et snapshot-controller installés), Ksmc peut
prendre un snapshot du volume de chaque service statique, au même horaire que les sauvegardes. Un snapshot se prend en quelques secondes
quelle que soit la taille du monde, et il reste dans le stockage du cluster.

```yaml
spec:
  static: true
  storage: {size: 10Gi, storageClassName: csi-rbd}        # une classe dont le pilote CSI fait des snapshots
  backup:
    schedule: "0 */6 * * *"
    archives: false                                       # seulement des snapshots (défaut : true, archives en plus)
    volumeSnapshots:
      className: csi-rbd-snapclass                        # vide : la VolumeSnapshotClass par défaut
      keep: 8                                             # vide : backup.keep
```

```bash
ksmc service snapshot create survie-1            # maintenant ; le serveur suspend ses écritures le temps de la prise
ksmc service snapshot list survie-1
ksmc service snapshot restore survie-1 survie-1-20261217-030000
```

- Pendant la prise, le serveur ne sauvegarde plus (`save-off`, `save-all flush`) ; il reprend dès que le stockage a pris le snapshot,
  et de lui-même après 3 minutes si le controller ne répond plus.
- La restauration arrête le service, supprime son volume, en crée un nouveau depuis le snapshot, puis redémarre le service.
  Le nouveau volume fait au moins la taille du snapshot.
- Les snapshots restent après la suppression du service ; seuls les planifiés sont soumis à `keep`.
- API : `GET|POST /api/v1/services/<service>/snapshots`, `DELETE .../snapshots/<nom>`, `POST .../snapshots/<nom>/restore`.

### Stockage S3

Par défaut, les templates `storage`, les logiciels téléchargés et les sauvegardes sont sur le volume du controller. Avec un bucket
compatible S3, ils y vont directement : le volume ne garde que les données des modules (permissions, sanctions...) et peut rester petit.

```bash
kubectl -n ksmc create secret generic ksmc-s3 --from-literal=access-key=... --from-literal=secret-key=...
helm upgrade ksmc oci://ghcr.io/reietsuu/charts/ksmc -n ksmc --reuse-values \
  --set storage.s3.bucket=ksmc --set storage.s3.endpoint=https://s3.fr-par.scw.cloud \
  --set storage.s3.region=fr-par --set storage.s3.existingSecret=ksmc-s3
```

- Au premier démarrage avec S3, les templates du volume sont envoyés dans le bucket (ils remplacent ceux qui s'y trouvaient), puis
  retirés du volume. Les sauvegardes existantes sont recopiées en arrière-plan. Les logiciels se retéléchargent.
- `storage.s3.prefix` range tout sous un dossier du bucket. La clé d'accès doit pouvoir lire, écrire, lister et supprimer.
- Revenir au volume ne rapatrie rien : copier le bucket avant (`aws s3 sync`, `rclone`...).
- Une sauvegarde du réseau contient les templates du bucket ; restaurée, elle les y renvoie.

### Copie des sauvegardes hors du cluster

Ksmc peut copier chaque sauvegarde vers un stockage compatible S3 (AWS, OVH, Scaleway, Cloudflare R2, MinIO...). Créez le bucket et une
clé d'accès limitée à ce bucket (lire, écrire, lister, supprimer), puis :

```bash
kubectl -n ksmc create secret generic ksmc-backup-s3 \
  --from-literal=access-key=... --from-literal=secret-key=...
helm upgrade ksmc deploy/helm/ksmc -n ksmc --reset-then-reuse-values \
  --set backups.offsite.endpoint=https://s3.eu-west-3.amazonaws.com \
  --set backups.offsite.region=eu-west-3 \
  --set backups.offsite.bucket=mes-sauvegardes \
  --set backups.offsite.existingSecret=ksmc-backup-s3
```

- Les sauvegardes déjà faites sont copiées aussi. La colonne « copie » du dashboard et de `ksmc service backup list` indique l'état.
- **Stockage distant en panne** : les sauvegardes continuent, les copies sont rattrapées ensuite. Événement `BackupCopyFailed`, métrique
  `ksmc_backup_copies_pending`.
- **Cluster ou volume perdu** : réinstallez Ksmc dans un namespace du même nom, avec la même configuration `backups.offsite`, puis restaurez la
  [sauvegarde du réseau](#sauvegarde-du-réseau) ou recréez la task statique. Dès que son service existe, `ksmc service backup list` montre les copies et `restore` les remet en place.
- `keep` et `delete` suppriment aussi la copie. Contre une suppression par erreur ou malveillante, activez les versions du bucket.
- Plusieurs clusters dans un même bucket : donnez à chacun son `backups.offsite.prefix`.
- Les archives contiennent des secrets : gardez le
  bucket privé et chiffré. Ajoutez-y une règle qui supprime les envois incomplets (*abort incomplete multipart uploads*).

### Sauvegarde du réseau

Elle contient les templates, les données des modules (permissions, sanctions, panneaux...), les tasks, les groupes et les autres ressources
Ksmc. Les mondes des services statiques ont leurs [propres sauvegardes](#sauvegardes).

```bash
helm upgrade ksmc deploy/helm/ksmc -n ksmc --reset-then-reuse-values \
  --set backups.network.schedule="0 4 * * *" --set backups.network.timeZone=Europe/Paris --set backups.network.keep=7
ksmc backup create                           # maintenant ; jamais supprimée automatiquement
ksmc backup list
ksmc backup restore 20261216-040000 --yes
```

La page « Sauvegardes » du dashboard propose les mêmes actions. Elles demandent la permission `ksmc.network.backup`, réservée au rôle
`admin` : une archive contient les secrets des templates.

- **Restaurer** sauvegarde d'abord l'état actuel, puis remplace les templates et les données des modules et redémarre le controller. Les
  joueurs connectés restent en jeu, mais une task modifiée peut redémarrer ses services. Les tasks créées depuis la sauvegarde sont gardées.
- **Nouveau cluster** : réinstallez Ksmc avec les mêmes valeurs. Si la [copie hors du cluster](#copie-des-sauvegardes-hors-du-cluster) est
  réglée, `ksmc backup list` montre les archives ; sinon envoyez un fichier téléchargé : `ksmc backup upload ksmc-20261216-040000.zip`.
- **Non inclus** : comptes et jetons du dashboard, Secrets Kubernetes (ex. accès à un dépôt git privé), journal d'audit. Les modules activés
  par `builtinModules` doivent l'être aussi dans les valeurs du nouveau cluster.
- Espace disque : `keep` × la taille des templates, sur le volume du controller.

### Mises à jour de configuration

Chaque service porte l'empreinte de la configuration effective (`ksmc.io/config-hash`). Quand la task ou
un de ses groupes change :

| `updateStrategy.type` | Effet |
|---|---|
| `RollingUpdate` (défaut) | remplace les services un par un (au plus `maxUnavailable` indisponibles) |
| `Recreate` | remplace tous les services obsolètes immédiatement |
| `OnRestart` | ne touche pas aux services existants ; les nouveaux utilisent la nouvelle configuration |

Si la mise à jour n'est pas terminée après `progressDeadlineSeconds` (défaut 600), la condition
`Progressing` passe à `False` (`ProgressDeadlineExceeded`).

### Autoscaling

Par défaut une task garde `minServiceCount` services (+ démarrages manuels). `spec.autoscaling` ajoute des
stratégies, combinées : la cible est la plus grande de leurs propositions, bornée par `minServiceCount` et
`maxServiceCount`. Exemple complet : la task `bedwars` de [`examples/04-tasks.yaml`](../examples/04-tasks.yaml).

| Champ | Défaut | Rôle |
|---|---|---|
| `strategies` | `[static]` | `players`, `schedule` ou une stratégie fournie par un module |
| `scaleUpThreshold` | 0.8 | `players` : un service de plus quand le remplissage moyen des services `Running` le **dépasse** |
| `idleStopSeconds` | 300 | `players` : un service vide depuis ce délai est arrêté (jamais sous le minimum) |
| `cooldownSeconds` | 60 | après une décision, pas de décision inverse avant ce délai |
| `maxConcurrentStarts` | 1 | services en démarrage simultanés au-delà du minimum |
| `preparedServices` | 0 | services démarrés d'avance, exclus du routage, promus quand il faut un service |
| `schedule` | — | règles `{from, to, timeZone, minServiceCount}` (cron Unix) : minimum entre `from` et `to` |

- **Remplissage** : joueurs / places des services routables `Running` (places annoncées par le bridge). Un service
  qui démarre ne compte pas encore : avec `maxConcurrentStarts: 1`, un seul démarrage à la fois.
- **Services vides** : l'instant depuis lequel chaque service est vide est mémorisé dans
  `status.autoscaling.emptySince` (il survit au redémarrage du controller) ; on arrête d'abord celui qui est vide
  depuis le plus longtemps.
- **Minimum programmé** (`schedule`) : appliqué immédiatement, sans limite de démarrages. Une règle est active
  entre une occurrence de `from` et l'occurrence suivante de `to` (les plages de nuit `0 22 * * *` → `0 6 * * *`
  fonctionnent). Après la plage, les services en trop s'arrêtent quand ils sont vides (si `players` est listé),
  sinon tout de suite.
- **Services préparés** : label `ksmc.io/prepared=true`, ignorés par les proxies. Quand il faut un service, un
  préparé (`Running` de préférence) est promu immédiatement (label retiré, événement `ServicePromoted`) et un
  nouveau préparé est démarré.
- **Transparence** : chaque décision produit un événement Kubernetes `ScaledUp`/`ScaledDown` sur la task
  (`kubectl describe mctask bedwars` → `2 → 3 : remplissage 85 % > seuil 80 %`) et un événement cloud
  `task.scaled` (`from`, `to`, `direction`, `reason`, `fill`). L'état courant est dans `status.autoscaling`
  (`desiredServices`, `observedFill`, `lastDecision`, `lastReason`, `lastScaleTime`).
- Les tasks avec autoscaling sont réévaluées toutes les 10 s (en plus des changements de joueurs).

### Autoscaling avec KEDA

[KEDA](https://keda.sh) peut piloter une task : elle a la sous-ressource `scale` de Kubernetes, et `replicas` y est
`minServiceCount`. KEDA règle donc le minimum ; `spec.autoscaling` peut toujours demander plus, jusqu'à `maxServiceCount`.

- Mettre `maxReplicaCount` au plus à `maxServiceCount` : au-delà, Kubernetes refuse la modification.
- `minReplicaCount: 0` arrête tous les services de la task quand la métrique est à zéro.
- Source de la métrique : Prometheus (`ksmc_players{task="lobby"}`, voir [OBSERVABILITY.md](OBSERVABILITY.md)), ou l'API REST
  de Ksmc avec un jeton (`metrics-api`, ci-dessous). Créer le jeton avec un compte qui n'a que `ksmc.task.read`.

```yaml
apiVersion: keda.sh/v1alpha1
kind: TriggerAuthentication
metadata: {name: ksmc-api, namespace: ksmc}
spec:
  secretTargetRef:
    - {parameter: token, name: keda-ksmc-token, key: token}   # kubectl create secret generic keda-ksmc-token --from-literal=token=ksmc_…
---
apiVersion: keda.sh/v1alpha1
kind: ScaledObject
metadata: {name: lobby, namespace: ksmc}
spec:
  scaleTargetRef: {apiVersion: ksmc.io/v1, kind: ServiceTask, name: lobby}
  minReplicaCount: 1
  maxReplicaCount: 10          # ≤ maxServiceCount
  triggers:
    - type: metrics-api
      authenticationRef: {name: ksmc-api}
      metadata:
        url: http://ksmc-controller.ksmc.svc:8080/api/v1/tasks/lobby
        valueLocation: status.onlinePlayers
        targetValue: "40"      # joueurs par service
        authMode: bearer
```

La CI installe KEDA dans son cluster et vérifie cet exemple (`scripts/e2e-keda.sh`).

## Groupes (`ServiceGroup`, `mcgroup`)

Un groupe partage une configuration (templates, options JVM, variables, propriétés, `podTemplate`) entre tasks.

```yaml
apiVersion: ksmc.io/v1
kind: ServiceGroup
metadata: {name: all-servers}
spec:
  targetEnvironments: [server]   # appliqué automatiquement à toutes les tasks "server"
  templates: [{name: global-plugins}]
  jvmOptions: ["-XX:+UseG1GC"]
  env: {TZ: Europe/Paris}
```

Ordre de fusion : groupes d'environnement (par nom) → groupes de `spec.groups` (dans l'ordre) → task.
Listes (templates, options JVM, arguments) concaténées ; maps (env, propriétés) : la valeur la plus spécifique
gagne ; `podTemplate` fusionné. La configuration retenue est visible dans `status.effective` de la task.
Une task qui référence un groupe inexistant ne crée aucun service (condition `Ready=False`, `GroupNotFound`).

## Réseau : proxies, fallback et bridges

### Exposer le réseau

Chaque task `proxy` reçoit un Service Kubernetes **du même nom** qui répartit les joueurs sur ses proxies prêts :

```yaml
apiVersion: ksmc.io/v1
kind: ServiceTask
metadata: {name: proxy}
spec:
  environment: proxy
  software: {name: velocity}
  minServiceCount: 2
  expose:
    type: LoadBalancer              # LoadBalancer (défaut) | NodePort | ClusterIP
    port: 25565
    # nodePort: 30565               # avec type NodePort
    maxPlayers: 1000                # affiché au ping (joueurs de tout le réseau / maximum)
    proxyProtocol: false            # true derrière un load balancer qui envoie le PROXY protocol
    externalTrafficPolicy: Local    # conserver l'IP source
    annotations: {}                 # ex. annotations de load balancer du fournisseur cloud
    loadBalancerSourceRanges: []
  forcedHosts:
    bedwars.example.com: bedwars    # se connecter par cet hôte envoie sur la task bedwars
  properties:
    ksmc.motd: "&6Mon réseau"
    ksmc.maintenance.whitelist: "Steve,Alex"     # joueurs admis pendant la maintenance
    ksmc.maintenance.message: "&cMaintenance en cours"
    ksmc.no-fallback.message: "Aucun lobby disponible"
    # ksmc.online-mode: "false"                 # réseau hors ligne (tests/LAN uniquement)
```

#### Répartiteur Ksmc devant les proxies

Le Service Kubernetes répartit les connexions au hasard et peut encore envoyer un joueur vers un proxy qui s'arrête. Avec
`expose.gateway`, le Service mène à un **répartiteur Ksmc** qui envoie chaque connexion au proxy prêt le moins rempli. Les proxies
arrêtés, en cours d'arrêt ou en cours de remplacement sont exclus. L'adresse réelle du joueur est transmise en PROXY protocol, et
Ksmc l'active sur les proxies :

```yaml
spec:
  environment: proxy
  minServiceCount: 3
  expose:
    type: LoadBalancer
    gateway:
      replicas: 2                   # répartiteurs (1 à 20), sans état ; défaut 2
      # resources: {requests: {cpu: 200m, memory: 256Mi}}
    # proxyProtocol: true           # si le load balancer du cloud envoie déjà le PROXY protocol : le répartiteur le lit
```

**Sans load balancer (bare metal, k3s)** : `gateway.hostPort` ouvre le port directement sur les nœuds qui portent un répartiteur.
L'adresse des joueurs arrive intacte, alors que le load balancer intégré de k3s (servicelb) la remplace par celle du nœud. Un répartiteur
par nœud au plus (`replicas` ≤ nombre de nœuds) ; le Service de la task devient ClusterIP pour ne pas ouvrir le port une seconde fois.

```yaml
  expose:
    gateway:
      replicas: 1                   # un nœud
      hostPort: 25565               # port des joueurs sur le nœud
```

**Anti-DDoS devant le réseau** (TCPShield ou autre) : avec `gateway.shield`, seuls les serveurs de l'anti-DDoS peuvent se connecter ;
toute autre connexion est fermée sans rien lire (un message par minute dans le journal du répartiteur). Leur en-tête PROXY protocol
est lu, et l'adresse réelle du joueur passe aux proxies. Retirer `shield` le désactive.

```yaml
  expose:
    gateway:
      hostPort: 25565
      shield:
        provider: tcpshield         # liste https://tcpshield.com/v4, intégrée et relue toutes les heures
        # cidrs: ["203.0.113.0/24"] # plages en plus ; seules, sans provider, pour un autre fournisseur
```

Chez TCPShield, déclarer comme backend l'adresse publique du nœud et le port (`hostPort`, ou celui du load balancer) et activer
le PROXY protocol. Une liste qui ne peut pas être relue garde la précédente ; sans réseau sortant, la copie intégrée à Ksmc sert.

Le répartiteur utilise l'image du controller (commande `gateway`) et lit seulement les CloudServices (compte `ksmc-gateway`). Une connexion
déjà ouverte reste sur son proxy. Il ne prend que le TCP : `expose.gateway` est refusé avec `expose.bedrock`, et les joueurs Bedrock
passent par une task proxy à part.

#### Joueurs Bedrock (téléphone, console, Windows)

Une task proxy dédiée accueille les joueurs Minecraft Bedrock ; ils rejoignent le même réseau que les joueurs Java :

```yaml
apiVersion: ksmc.io/v1
kind: ServiceTask
metadata: {name: bedrock}
spec:
  environment: proxy
  software: {name: velocity}        # ou bungeecord
  static: true                      # garde l'identité de Geyser : les joueurs ne confirment l'adresse qu'une fois
  minServiceCount: 1
  maxServiceCount: 1                # plusieurs proxies : voir plus bas
  expose:
    bedrock:
      port: 19132                   # ouvert en TCP et en UDP ; nodePort possible avec type NodePort
      advertiseAddresses: [play.example.com]
```

- Les plugins Geyser et Floodgate sont téléchargés et réglés automatiquement ; aucun compte Java n'est demandé aux joueurs.
- **Ouvrir le port en TCP et en UDP** sur le pare-feu. Le load balancer doit accepter les deux sur la même adresse.
- `advertiseAddresses` est l'adresse publique que les joueurs utilisent. Vide : celle du load balancer si elle est connue au démarrage du
  proxy, sinon Geyser essaie de la trouver.
  Un nom introuvable au démarrage empêche les joueurs Bedrock d'entrer : le journal du proxy affiche `signaling could not start`.
- **Plusieurs proxies** : un joueur Bedrock ouvre une connexion TCP, puis une en UDP qui doit arriver au même proxy. Chaque proxy reçoit
  donc son propre Service UDP (`<proxy>-bedrock`) et donne son adresse au joueur ; le TCP reste commun.
  - `type: NodePort` avec `advertiseAddresses` : les adresses publiques des nœuds, sans port. Chaque proxy y ajoute le sien, choisi par
    Kubernetes : ouvrir en UDP toute la plage des NodePort (30000-32767) sur le pare-feu.
  - `type: LoadBalancer` sans `advertiseAddresses` : une adresse publique par proxy. Un proxy attend la sienne avant de démarrer.
- Autres réglages : `plugins/Geyser-Velocity/config.yml` dans un template. Le fichier `plugins/Geyser-Velocity.jar` d'un template remplace
  celui qui est téléchargé.
- Geyser se présente comme un client Java récent : pour des serveurs d'une autre version, ajouter ViaVersion.

Les serveurs de jeu ne sont jamais exposés. Avec un CNI qui applique les NetworkPolicy,
`--set networkPolicy.enabled=true` interdit l'accès à leur port Minecraft à tout autre Pod que les proxies.

### Lobbies et fallback

Une task serveur marquée `fallback` reçoit les joueurs à la connexion et après une expulsion :

```yaml
spec:
  fallback: {enabled: true, priority: 10, permission: ""}   # permission optionnelle (ex. lobby.vip)
```

Le proxy choisit, parmi les services `Running` des tasks fallback accessibles au joueur, ceux de la plus haute
priorité, puis le **moins rempli**. Sans fallback disponible, le joueur est déconnecté avec `ksmc.no-fallback.message`.
Pendant la maintenance (`maintenance: true` sur la task proxy), seuls les joueurs de la liste blanche ou ayant la
permission `ksmc.maintenance.bypass` peuvent entrer.

**Retour au lobby.** En jeu, `/hub` (ou `/lobby`, `/l`) envoie le joueur sur un lobby choisi avec les mêmes règles, sur Velocity,
BungeeCord et Waterfall. La commande est ouverte à tous. Un joueur déjà sur un lobby y reste, sauf si un lobby plus prioritaire lui est
accessible. Réglages (`properties` de la task proxy, lus au démarrage du proxy) :

| Propriété | Défaut | Effet |
|---|---|---|
| `ksmc.hub.commands` | `hub,lobby,l` | noms de la commande, séparés par des virgules ; `""` : désactivée |
| `ksmc.hub.already-message` | `&eTu es déjà sur un lobby.` | réponse à un joueur déjà sur un lobby |

Sans lobby disponible, le joueur reste où il est et reçoit `ksmc.no-fallback.message`. Un nom déjà enregistré par un autre plugin du proxy
lui est laissé (avertissement dans le log).

### Plusieurs proxies

Une task proxy peut avoir plusieurs services (`minServices: 2`, autoscaling) et un namespace peut avoir plusieurs
tasks proxy. Les proxies partagent les serveurs et le registre des joueurs ; les réglages ci-dessous sont des
`properties` de la task proxy.

**Session unique.** Un joueur ne peut être connecté qu'à un seul proxy du réseau, toutes tasks proxy confondues.

| Propriété | Défaut | Effet |
|---|---|---|
| `ksmc.duplicate-login` | `deny` | `deny` : la nouvelle connexion est refusée ; `replace` : l'ancienne session est expulsée |
| `ksmc.duplicate-login.message` | `Tu es déjà connecté au réseau.` | message de refus (`deny`) |
| `ksmc.duplicate-login.replaced-message` | `Tu t'es connecté depuis un autre endroit.` | message de l'ancienne session (`replace`) |

Le pseudo compte aussi, sans tenir compte de la casse (en mode hors ligne, `Steve` et `steve` ont des UUID
différents mais restent une seule session). Une session restée sur un proxy qui ne tourne plus est ignorée. Si le cloud est injoignable, la connexion est acceptée.

**Commandes réseau.** Elles agissent sur tout le réseau, quel que soit le proxy du joueur, et marchent aussi depuis
la console du proxy (`ksmc service cmd proxy-1 glist`).

| Commande | Permission | Effet |
|---|---|---|
| `/glist [task]` | `ksmc.command.glist` | nombre de joueurs du réseau et répartition par serveur |
| `/find <joueur>` | `ksmc.command.find` | proxy et serveur actuels du joueur |
| `/send <joueur> <service\|task>` | `ksmc.command.send` | envoie le joueur sur ce service, ou sur le moins rempli de la task |
| `/alert <message>` | `ksmc.command.alert` | message à tous les joueurs de tous les proxies (préfixe `ksmc.alert.prefix`) |

Elles remplacent les `/glist` et `/send` de Velocity (qui ne voient que le proxy local). Avec
`ksmc.commands.replace-builtin: "false"`, les commandes de Velocity restent en place et celles de Ksmc s'utilisent
sous la forme `/ksmc glist`, `/ksmc send …`.

**Arrêt sans coupure.** Quand un proxy s'arrête (réduction de la task, mise à jour, `ksmc service stop`, suppression
du Pod), ses joueurs sont envoyés vers un autre proxy `Running` de la même task avant la fermeture :

- client **1.20.5 ou plus récent** : transfert automatique (paquet Transfer) vers l'adresse qu'il avait utilisée
  pour se connecter, le joueur n'a rien à faire ;
- client plus ancien, ou dernier proxy de la task : déconnexion avec `ksmc.transfer.fallback-message`.

| Propriété | Défaut | Effet |
|---|---|---|
| `ksmc.transfer.enabled` | `true` | `false` : pas de transfert, tout le monde reçoit le message de repli |
| `ksmc.transfer.address` | adresse utilisée par le joueur | `hôte[:port]` public du réseau (ex. derrière un DNS différent) |
| `ksmc.transfer.delay-ms` | `1500` | attente avant transfert, le temps que le Pod quitte le Service |
| `ksmc.transfer.fallback-message` | `Le proxy redémarre, reconnecte-toi.` | message des joueurs non transférés |

Ksmc active `accepts-transfers` dans `velocity.toml` pour que les proxies acceptent les joueurs transférés.

**Proxy figé (chien de garde).** Le bridge vérifie, depuis son propre thread, que le planificateur et le bus
d'événements de Velocity répondent. Sans réponse pendant `ksmc.watchdog.timeout-seconds`, le proxy est déclaré
figé : il sort du Service (sonde `/ready` en échec), transfère ses joueurs comme lors d'un arrêt, écrit l'état de
ses threads dans ses logs puis s'arrête (code 70) et la task le remplace. Événement `service.frozen` et métrique
`ksmc_service_frozen_total`.

| Propriété | Défaut | Effet |
|---|---|---|
| `ksmc.watchdog.enabled` | `true` | `false` : pas de chien de garde |
| `ksmc.watchdog.timeout-seconds` | `30` | silence toléré avant de déclarer le proxy figé (minimum 5) |
| `ksmc.watchdog.drain-timeout-seconds` | `10` | durée maximale du transfert des joueurs avant l'arrêt |
| `ksmc.watchdog.test` | `false` | active la commande console `ksmc freeze-test` (tests uniquement) |

Limite : un **crash net** (JVM tuée, mémoire épuisée) coupe forcément les joueurs, leur connexion se termine dans
le process. Ils se reconnectent par le Service, qui les envoie sur un proxy sain ; leur ancienne session ne les
bloque pas.

**Plusieurs tasks proxy.** Chaque task proxy a son propre Service (exposition), ses forced hosts, sa maintenance
et son maximum de joueurs ; toutes partagent les serveurs et le registre des joueurs, et la session unique vaut
pour tout le réseau. Le ping affiche les joueurs de tout le réseau, ou seulement ceux de la task avec
`ksmc.player-count.scope: task`. Le transfert à l'arrêt reste à l'intérieur d'une task.
Exemple : [`examples/07-multiproxy.yaml`](../examples/07-multiproxy.yaml).

### Bridges

Ksmc ajoute automatiquement un bridge à chaque service (`spec.bridge.enabled: false` pour le désactiver) :

| Logiciel | Bridge | Versions | Rôle |
|---|---|---|---|
| Velocity | plugin | API 4.x (Velocity 4) | enregistrement dynamique, fallback, forced hosts, maintenance, ping global, joueurs |
| BungeeCord / Waterfall | plugin | BungeeCord 1.8+ | idem |
| Paper / Spigot / Folia | plugin | 1.8.8 → dernière | état (joueurs, TPS, motd, état personnalisé), actions joueurs |
| Fabric | mod (+ Fabric API ajoutée) | 26.x | état, actions joueurs |
| NeoForge | mod | 26.x | état, actions joueurs |
| Forge (legacy) | — | — | pas de bridge : état par Server List Ping |

Sans bridge, un service fonctionne normalement : son état vient du ping du wrapper.

BungeeCord exige au moins un serveur dans `config.yml` : la configuration générée déclare un serveur factice
`ksmc-placeholder` (injoignable, restreint) comme serveur par défaut ; le bridge redirige chaque connexion
vers le serveur choisi (forced host ou fallback).

**Forwarding** : les serveurs sont configurés automatiquement selon les proxies du namespace — `modern`
(Velocity : Paper 1.13+ via `paper-global.yml`/`paper.yml`, Fabric via FabricProxy-Lite ajouté automatiquement),
sinon `legacy` (BungeeCord : `spigot.yml` `bungeecord: true`). Pour Forge/NeoForge, choisir le mode avec
`bridge.forwarding` selon le mod de forwarding installé. Un serveur Spigot (non Paper) derrière Velocity doit
utiliser `bridge.forwarding: legacy` côté proxy.

### Joueurs

Les proxies tiennent le registre des joueurs connectés (bucket `players`) et publient `player.login`,
`player.server-switch` et `player.disconnect`. Un joueur d'un proxy disparu sort du registre en moins de 30 s.

## Logiciels (`SoftwareDefinition`, `mcsw`)

Le chart installe douze définitions : `paper`, `folia`, `purpur`, `pufferfish`, `spigot`, `fabric`, `forge`, `neoforge`, `sponge`
(serveurs) et `velocity`, `waterfall`, `bungeecord` (proxies).

```bash
kubectl get mcsw            # colonne LATEST : dernière version stable connue
kubectl get mcsw paper -o jsonpath='{.status.versions}'
```

| Résolveur | Logiciels | Versions acceptées |
|---|---|---|
| `papermc` | Paper, Folia, Velocity, Waterfall | `latest`, `1.21.4`, `1.21.4@232` (build) |
| `purpur` | Purpur | `latest`, `1.21.11`, `1.21.11@2568` (build) |
| `sponge` | SpongeVanilla (paramètre `artifact` pour un autre artefact de SpongePowered) | `latest` (recommandée), `1.21.10`, `1.21.10@1.21.10-17.0.0` (build) |
| `buildtools` | Spigot / CraftBukkit (construit une fois par un Job) | `latest`, `1.8.8`… |
| `fabric-meta` | Fabric | `latest`, `1.21.4`, `1.21.4@0.16.10` (loader) |
| `forge-installer` | Forge (installé une fois par un Job) | `1.20.1` (recommended), `1.20.1@47.3.0` |
| `neoforge-installer` | NeoForge 1.20.2+ | `1.21.1`, `1.21.1@21.1.262` |
| `github-releases` | BungeeCord (fichier joint aux releases d'un dépôt GitHub) | `latest`, numéro de build |
| `jenkins` | artefact d'un job Jenkins (`url`, `artifact`) | `latest`, numéro de build |
| `jenkins` avec `lines` | Pufferfish (un job par version de Minecraft) | `latest`, `1.21`, `1.21@39` (build) |
| `url` | n'importe quel JAR | modèle `https://…/{version}.jar` |
| `upload` | JAR envoyé au controller (Spigot compilé chez soi, fork) | versions envoyées, `latest` = la dernière envoyée |
| `git` | fork construit depuis son dépôt (une fois par ref, dans un Job) | celles de `versions`, ou toute version dont la ref existe |

La version de Java est choisie automatiquement (8 jusqu'à 1.16.5, 17 jusqu'à 1.20.4, 21 jusqu'à 1.21.x,
25 pour 26.x) ou imposée par la source (PaperMC) ; l'image runtime correspondante est
`ghcr.io/reietsuu/ksmc-runtime:<version>-java<N>`. Pour imposer une image : `software.image`.

Logiciel personnalisé :

```yaml
apiVersion: ksmc.io/v1
kind: SoftwareDefinition
metadata: {name: mon-paper}
spec:
  environment: server
  family: paper            # détermine la configuration réseau appliquée
  resolver:
    type: url
    params:
      url: https://exemple.org/paper-{version}.jar
      versions: "1.21.4"
  javaVersions: [{minecraft: "1.20.5+", java: 21}]
```

### Son propre Spigot ou un fork

Le champ `family` dit à Ksmc ce que le logiciel est (`spigot`, `paper`, `velocity`...) : il choisit la configuration réseau
et le bridge. Un fork de Paper garde `family: paper`, un Spigot modifié `family: spigot`.

**JAR compilé chez soi** (résolveur `upload`) : rien à héberger, le JAR va dans le stockage du controller.

```yaml
apiVersion: ksmc.io/v1
kind: SoftwareDefinition
metadata: {name: mon-spigot}
spec:
  environment: server
  family: spigot
  resolver: {type: upload}
  javaVersions: [{minecraft: "1.20.5+", java: 21}]
```

```bash
ksmc software upload mon-spigot 1.21.4 ./spigot-1.21.4.jar   # renvoyer la même version remplace le JAR
ksmc software uploads mon-spigot
```

Une task utilise ensuite `software: {name: mon-spigot, version: 1.21.4}` (ou `latest`, la dernière version envoyée).
Les services déjà démarrés gardent leur JAR ; les suivants prennent le nouveau.

**Fork construit depuis git** (résolveur `git`) : un Job (image JDK + git) clone le dépôt, lance la construction et garde
le JAR. La construction n'a lieu qu'une fois par ref ; les services attendent en phase `Preparing`.

```yaml
apiVersion: ksmc.io/v1
kind: SoftwareDefinition
metadata: {name: mon-fork}
spec:
  environment: server
  family: paper
  resolver:
    type: git
    params:
      url: https://github.com/moi/mon-fork.git
      ref: "ver/{version}"            # branche, tag ou commit ; défaut {version}
      versions: "1.21.4"               # la première = latest
      command: "sh ./gradlew applyPatches createMojmapPaperclipJar --no-daemon"
      artifact: "build/libs/*-paperclip-*.jar"   # glob ; défaut build/libs/*.jar (le plus gros, hors sources/javadoc)
      memory: 6Gi                      # limite du Job (défaut 3Gi ; paperweight en demande davantage)
      secretRef: git-cred              # dépôt privé : Secret avec username / password (jeton)
  javaVersions: [{minecraft: "1.20.5+", java: 21}]
```

Sans `command` : `sh ./gradlew build -x test --no-daemon` si le dépôt a un `gradlew`, sinon `sh ./mvnw -B -DskipTests package` si le dépôt a un `mvnw` (l'image de build n'a pas Maven : pour `mvn` ou
un autre outil, l'installer dans `command`).
Le Secret se crée dans le namespace de Ksmc :
`kubectl create secret generic git-cred --from-literal=username=moi --from-literal=password=<jeton>`.
Une branche qui avance n'est pas reconstruite d'elle-même : `ksmc software rebuild mon-fork 1.21.4` (un tag par version
évite la question). Changer l'URL, la ref, la commande ou l'artefact donne un nouvel artefact. Logs : `kubectl logs job/ksmc-build-…`
(nom dans le statut du service). La construction a 1 h au plus.

## Templates (`ServiceTemplate`, `mctpl`)

Un template est une source de fichiers copiés dans le dossier du service avant le démarrage.
Une seule source par template :

```yaml
spec: {storage: {path: lobby/default}}                  # Template Store du controller
spec: {git: {url: https://github.com/moi/tpl.git, ref: main, path: lobby, secretRef: git-cred}}
spec: {http: {url: https://exemple.org/tpl.tar.gz, sha256: "…"}}   # zip ou tar.gz
spec: {configMap: {name: lobby-config}}                 # clé "plugins__Hello__config.yml" → plugins/Hello/config.yml
spec: {image: {image: ghcr.io/moi/tpl:1, path: /template}}         # dossier copié depuis une image
```

Ordre d'application : templates des groupes d'environnement → groupes référencés → task → service ;
un fichier appliqué plus tard remplace le précédent. Un template marqué `optional: true` absent
n'empêche pas le démarrage.

Pour un service **statique**, les templates ne sont appliqués qu'au premier démarrage : les données
des joueurs ne sont jamais écrasées.

Sauvegarder un service vers un template à l'arrêt :

```yaml
spec:
  deployOnStop:
    template: build/world
    excludes: ["logs/", "cache/", "*.log"]
```

## Services (`CloudService`, `mcsvc`)

Un `CloudService` est une instance. Il est normalement créé par une task, mais peut l'être seul :

```yaml
apiVersion: ksmc.io/v1
kind: CloudService
metadata: {name: sandbox}
spec:
  environment: server
  software: {name: paper, version: latest}
  memoryMb: 1024
  restartPolicy: OnFailure      # Never | OnFailure | Always
```

```bash
kubectl get mcsvc                       # TASK, PHASE, PLAYERS, AGE
kubectl get mcsvc -o wide               # + STATE, ADDRESS
kubectl describe mcsvc sandbox          # événements : PodCreated, PhaseRunning, ...
kubectl logs sandbox -c server -f       # console du serveur
kubectl attach -it sandbox -c server    # taper des commandes (ex. "list"), Ctrl+P Ctrl+Q pour quitter
```

Phases : `Pending` → `Preparing` (téléchargement, construction, templates) → `Starting` → `Running`
(le serveur répond au ping) → `Stopping` → `Stopped`, ou `Failed` avec une raison :

| Raison | Signification |
|---|---|
| `SoftwareNotFound` | `SoftwareDefinition` absente |
| `SoftwareResolutionFailed` | version inexistante |
| `SoftwareDownloadFailed` | téléchargement / construction en échec ; une construction est relancée après 5 min, puis 10, 20, 40 et 60 min |
| `TemplateUnavailable` | template requis introuvable ou illisible |
| `ServerCrashed` / `OOMKilled` | le serveur s'est arrêté en erreur / manque de mémoire |
| `Unschedulable` (en `Pending`) | aucun nœud n'a les ressources demandées |

Avec le bridge, le statut porte aussi l'état remonté par le serveur (toutes les 5 s, au plus une écriture toutes
les 2 s) : joueurs, `motd`, `state`, `tps`, et la JVM du serveur — `heapUsedBytes`, `heapMaxBytes` (tas, octets),
`gcCount`, `gcTimeMillis` (collectes GC et durée cumulée depuis le démarrage). Ces champs n'ont pas de colonne
`kubectl get` : `kubectl get mcsvc sandbox -o yaml`, l'API REST ou le dashboard les montrent.

Arrêter sans supprimer : `kubectl patch mcsvc sandbox --type merge -p '{"spec":{"desiredState":"Stopped"}}'`.
Un service statique (`static: true`) conserve son volume (`<nom>-data`) même après suppression.

### Personnaliser le Pod

`podTemplate` accepte n'importe quel fragment de Pod Kubernetes, fusionné avec celui généré par Ksmc
(conteneurs et volumes fusionnés par nom) :

```yaml
spec:
  podTemplate:
    metadata:
      annotations: {prometheus.io/scrape: "true"}
    spec:
      nodeSelector: {pool: games}
      tolerations: [{key: games, operator: Exists}]
      priorityClassName: high
      containers:
        - name: server
          resources: {limits: {cpu: "2"}}
        - name: sidecar
          image: busybox
          command: ["sleep", "infinity"]
```

Mémoire : `memoryMb` fixe le heap Java ; la limite du conteneur ajoute 30 % (au moins 512 Mio) pour la mémoire
hors heap de la JVM. Prévoir au moins 1024 Mo de heap pour un serveur moderne.
