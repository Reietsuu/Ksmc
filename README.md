# Ksmc — Kubernetes Server Minecraft Cloud

Ksmc est un cloud Minecraft dans l'esprit de [CloudNet](https://github.com/CloudNetService/CloudNet), construit
nativement sur Kubernetes : tasks, groupes, templates, services statiques/dynamiques, bridge proxy/serveurs,
messagerie entre services, modules — avec toute la puissance de Kubernetes (scheduling, volumes, affinités,
autoscaling, observabilité).

Spécifications et historique de conception : [OpenSpec](https://github.com/Fission-AI/OpenSpec), voir
`openspec/specs/` (capacités) et `openspec/changes/archive/` (changes).

![Dashboard](docs/images/dashboard/overview.png)

**[Commencer : le tutoriel](#tutoriel--de-zéro-à-un-réseau-en-ligne)**

## Fonctionnalités

- **Logiciels** : Paper, Folia, Spigot/Bukkit (BuildTools), Velocity, BungeeCord, Waterfall, Fabric, Forge, NeoForge ;
  versions résolues automatiquement, Java choisi selon la version de Minecraft (8 à 25).
- **Gestion** par **kubectl** (CRDs `ksmc.io`), **API REST** (OpenAPI), **CLI `ksmc`** et **dashboard web** temps réel,
  toutes cohérentes entre elles, avec comptes, rôles, jetons et audit.
- **Tasks et groupes** : services dynamiques ou statiques persistants, mises à jour progressives, maintenance,
  détection des crashs en boucle.
- **Templates** : stockage intégré (éditable dans le dashboard), git, http, ConfigMap, image OCI.
- **Bridge** : enregistrement dynamique des serveurs dans les proxies, fallback, forced hosts, registre des joueurs,
  actions (envoi, message, expulsion), console des services.
- **Messagerie** (NATS) : channels, requêtes/réponses, événements, clé-valeur, pour plugins et modules.
- **Modules** (SPI) : routes REST, commandes CLI, pages du dashboard, métriques, résolveurs, sources de templates…
- **Autoscaling** par remplissage et par horaire, services préparés à l'avance.
- **Observabilité** : métriques Prometheus (controller et services : joueurs, TPS, JVM), alertes, tableau de bord
  Grafana, logs JSON.

## Tutoriel : de zéro à un réseau en ligne

À la fin, vous aurez un proxy, un lobby et un serveur survie reliés entre eux. Comptez 20 à 30 minutes.

1. [Préparer la machine](#1-préparer-la-machine) · 2. [Installer Ksmc](#2-installer-ksmc) · 3. [Se connecter](#3-se-connecter) ·
   4. [Démarrer un proxy et un lobby](#4-démarrer-un-proxy-et-un-lobby) · 5. [Rejoindre en jeu](#5-rejoindre-en-jeu)
6. [Ajouter un serveur et le relier](#6-ajouter-un-serveur-et-le-relier) · 7. [Démarrer, arrêter, redémarrer](#7-démarrer-arrêter-redémarrer) ·
   8. [Ajouter des plugins](#8-ajouter-des-plugins) · 9. [Sauvegarder](#9-sauvegarder)
10. [Mettre à jour](#10-mettre-à-jour) · 11. [Désinstaller](#11-désinstaller) · [En cas de problème](#en-cas-de-problème)

### Les mots à connaître

| Mot | Sens |
|---|---|
| **Task** | la recette d'un type de serveur (« un lobby Paper, toujours au moins 1 ») ; Ksmc démarre et remplace les serveurs pour la respecter |
| **Service** | un serveur ou un proxy qui tourne, nommé `<task>-<numéro>` : `lobby-1` |
| **Dynamique** | service jetable : il repart de zéro à chaque fois (lobby, mini-jeux) |
| **Statique** | service qui garde son nom et ses fichiers (survie, créatif) |
| **Template** | dossier de fichiers (plugins, configurations, monde) copié dans un service avant son démarrage |

### 1. Préparer la machine

Il faut un serveur Linux avec environ 4 processeurs et 8 Go de mémoire libres, `git`, `curl`, `unzip`, et **Java 21 ou plus** pour la
commande `ksmc`.

**Pas encore de Kubernetes ?** [k3s](https://k3s.io) l'installe en une commande, sur une seule machine :

```bash
curl -sfL https://get.k3s.io | sh -
mkdir -p ~/.kube && sudo cp /etc/rancher/k3s/k3s.yaml ~/.kube/config && sudo chown "$USER" ~/.kube/config
export KUBECONFIG=~/.kube/config
```

**Vous avez déjà un cluster** (version 1.30 ou plus) : il doit avoir une StorageClass par défaut, et `kubectl` doit pointer dessus.

Télécharger ensuite Ksmc et les outils `kubectl` et `helm` (dans `.tools/bin`, sans toucher au système) :

```bash
git clone https://github.com/Reietsuu/Ksmc.git && cd Ksmc
scripts/tools.sh
export PATH="$PWD/.tools/bin:$PATH"
kubectl get nodes          # au moins un nœud « Ready »
```

### 2. Installer Ksmc

`minecraft.acceptEula=true` signifie que vous acceptez le [contrat de Minecraft](https://aka.ms/MinecraftEULA). Sans cela, aucun serveur ne
démarre.

```bash
helm dependency update deploy/helm/ksmc
helm install ksmc deploy/helm/ksmc -n ksmc --create-namespace --set minecraft.acceptEula=true --wait --timeout 10m
kubectl -n ksmc get pods   # ksmc-controller-… et ksmc-nats-0 en « Running »
```

### 3. Se connecter

Installer la commande `ksmc` :

```bash
VERSION=$(awk '/^version:/{print $2}' deploy/helm/ksmc/Chart.yaml)
curl -fLo ksmc-cli.zip "https://github.com/Reietsuu/Ksmc/releases/download/v$VERSION/ksmc-cli-$VERSION.zip"
unzip -q ksmc-cli.zip -d ~/ksmc-cli && rm ksmc-cli.zip
export PATH="$HOME/ksmc-cli/ksmc-$VERSION/bin:$PATH"
```

Ajoutez les lignes `export` à votre `~/.bashrc`, avec les chemins complets, pour garder les commandes dans les prochains terminaux.

Ouvrir l'accès au controller, **dans un second terminal à laisser ouvert** :

```bash
kubectl -n ksmc port-forward svc/ksmc-controller 8080
```

Afficher le mot de passe initial, puis se connecter. Ksmc demande aussitôt d'en choisir un nouveau :

```bash
kubectl -n ksmc get secret ksmc-admin -o jsonpath='{.data.password}' | base64 -d; echo
ksmc login http://localhost:8080
```

Le **dashboard** est sur <http://localhost:8080>, avec le compte `admin`. Si Ksmc est sur un serveur distant, lancez d'abord ceci sur votre
ordinateur : `ssh -L 8080:localhost:8080 vous@votre-serveur`.

### 4. Démarrer un proxy et un lobby

Créer un fichier `mon-reseau.yaml` :

```yaml
# Le proxy : l'adresse où les joueurs se connectent.
apiVersion: ksmc.io/v1
kind: ServiceTask
metadata: {name: proxy}
spec:
  environment: proxy
  software: {name: velocity, version: latest}
  memoryMb: 512
  minServiceCount: 1
  expose: {type: LoadBalancer, port: 25565}
  properties:
    ksmc.motd: "&6Mon réseau"
---
# Le lobby : les joueurs y arrivent en se connectant (fallback).
apiVersion: ksmc.io/v1
kind: ServiceTask
metadata: {name: lobby}
spec:
  environment: server
  software: {name: paper, version: latest}
  memoryMb: 1024
  minServiceCount: 1
  fallback: {enabled: true, priority: 10}
```

Le lancer et suivre le démarrage :

```bash
kubectl -n ksmc apply -f mon-reseau.yaml
ksmc service list          # à relancer jusqu'à voir « Running » partout
```

Le premier démarrage télécharge les logiciels : de une à cinq minutes.

### 5. Rejoindre en jeu

```bash
kubectl -n ksmc get svc proxy      # colonne EXTERNAL-IP
kubectl -n ksmc get mcsw paper     # colonne LATEST : version de Minecraft du lobby
```

Dans Minecraft (Java, compte officiel, même version que le lobby), ajouter un serveur avec l'adresse `EXTERNAL-IP`. Depuis Internet, utiliser
l'adresse publique de la machine et ouvrir le port **25565 en TCP** sur le pare-feu.

Si `EXTERNAL-IP` reste sur `<pending>`, le cluster ne sait pas créer d'adresse publique. Deux solutions :

- pour essayer depuis la même machine : `kubectl -n ksmc port-forward svc/proxy 25565`, puis l'adresse `localhost` ;
- pour de vrai : dans `mon-reseau.yaml`, mettre `expose: {type: NodePort, nodePort: 30565}`, appliquer de nouveau, puis utiliser
  `<ip-de-la-machine>:30565`.

Autres cas : [joueurs Bedrock](docs/USAGE.md#joueurs-bedrock-téléphone-console-windows), [toutes les options du réseau](docs/USAGE.md#réseau--proxies-fallback-et-bridges).

### 6. Ajouter un serveur et le relier

**Au proxy : rien à faire.** Chaque serveur créé dans le même namespace est ajouté au proxy dès qu'il est prêt, et retiré quand il s'arrête. Pas
d'adresse, de port ni de secret à recopier.

```bash
ksmc task create survie -s paper:latest -m 2048 --static
ksmc service list -t survie        # attendre « Running »
ksmc service logs proxy-1 -n 200 | grep "serveur ajouté"
```

**À un autre serveur : envoyer les joueurs de l'un à l'autre.** Trois façons :

| Façon | Comment |
|---|---|
| Commande | `ksmc player send Steve --task survie` dans un terminal, ou `/send Steve survie` en jeu (permission `ksmc.command.send`) |
| Panneau ou personnage dans le lobby | module `signs` : voir [Panneaux](docs/SIGNS.md) |
| Adresse dédiée | `survie.example.com` mène droit à la survie (ci-dessous) |

Pour l'adresse dédiée, faire pointer ce nom vers le proxy dans votre DNS, puis l'ajouter à la task `proxy` de `mon-reseau.yaml`, au même niveau
que `expose`, et appliquer de nouveau :

```yaml
  forcedHosts:
    survie.example.com: survie
```

Modifier la task `proxy` remplace le proxy. Faites-le quand le réseau est calme, ou avec [plusieurs proxies](docs/USAGE.md#plusieurs-proxies).

**À un second proxy :** créer une autre task `proxy` avec un autre nom. Elle partage automatiquement les mêmes serveurs et les mêmes joueurs.
Exemple : [`07-multiproxy.yaml`](examples/07-multiproxy.yaml).

**À un autre cluster Kubernetes :** pas encore possible. Tous les serveurs d'un réseau doivent être dans le même cluster et le même namespace
([feuille de route](docs/ROADMAP.md)).

### 7. Démarrer, arrêter, redémarrer

Ksmc garde toujours le nombre de serveurs demandé par la task. **Arrêter un seul service le fait donc remplacer ou redémarrer ; pour l'arrêter
vraiment, on désactive sa task.**

| Je veux… | Commande |
|---|---|
| Voir ce qui tourne | `ksmc service list` |
| Redémarrer un serveur | `ksmc service restart lobby-1` |
| Démarrer un lobby de plus | `ksmc task start lobby` |
| Arrêter ce lobby en trop | `ksmc service stop lobby-2` |
| Avoir toujours 3 lobbies | `kubectl -n ksmc scale mctask lobby --replicas=3` |
| Fermer l'entrée aux joueurs | `ksmc task maintenance proxy on` (puis `off`) |
| Ouvrir la console d'un serveur | `ksmc service console lobby-1` (Ctrl+D pour quitter) |
| Envoyer une commande | `ksmc service cmd lobby-1 say Bonjour` |

Arrêter tous les serveurs d'une task, puis les relancer :

```bash
kubectl -n ksmc patch mctask survie --type merge -p '{"spec":{"enabled":false}}'
kubectl -n ksmc patch mctask survie --type merge -p '{"spec":{"enabled":true}}'
```

Arrêter **tout le réseau** (mettre `true` pour le relancer) :

```bash
for t in $(kubectl -n ksmc get mctask -o name); do
  kubectl -n ksmc patch "$t" --type merge -p '{"spec":{"enabled":false}}'
done
```

Un serveur statique retrouve ses fichiers en redémarrant. Un serveur dynamique repart de zéro.

Supprimer une task et ses serveurs : `ksmc task delete survie`. Le monde d'un serveur statique reste sur le disque, dans le volume
`survie-1-data`. Pour l'effacer définitivement : `kubectl -n ksmc delete pvc survie-1-data`.

### 8. Ajouter des plugins

Mettre les fichiers dans un dossier, l'envoyer comme template, puis le rattacher au lobby :

```bash
mkdir -p mon-lobby/plugins         # y copier les .jar des plugins
ksmc template push lobby/default ./mon-lobby
kubectl -n ksmc apply -f - <<'EOF'
apiVersion: ksmc.io/v1
kind: ServiceTemplate
metadata: {name: lobby-default}
spec: {storage: {path: lobby/default}}
EOF
kubectl -n ksmc patch mctask lobby --type merge -p '{"spec":{"templates":[{"name":"lobby-default"}]}}'
```

Les lobbies sont remplacés avec les nouveaux fichiers. Après un prochain `template push`, lancer `ksmc service restart lobby-1`. Les templates se
modifient aussi dans le dashboard.

Un serveur statique ne lit ses templates qu'à son **tout premier** démarrage, pour ne jamais écraser ses données.

### 9. Sauvegarder

```bash
ksmc service backup create survie-1        # le monde et les fichiers d'un serveur statique
ksmc service backup list survie-1
ksmc backup create                         # les tasks, les templates et les données des modules
```

Pour restaurer : `ksmc service backup restore survie-1 <sauvegarde>`. Sauvegardes automatiques et copie hors du cluster :
[Utilisation](docs/USAGE.md#sauvegardes).

### 10. Mettre à jour

Lire d'abord les [notes de version](https://github.com/Reietsuu/Ksmc/releases), puis, dans le dossier `Ksmc` :

```bash
git pull
helm dependency update deploy/helm/ksmc
kubectl apply --server-side --force-conflicts -f deploy/helm/ksmc/crds/   # avant le reste : Helm ne le fait pas
helm upgrade ksmc deploy/helm/ksmc -n ksmc --reset-then-reuse-values
```

Redémarrer ensuite chaque service une fois, proxies compris. Refaire aussi l'installation de la commande `ksmc` ([étape 3](#3-se-connecter)).

### 11. Désinstaller

```bash
helm uninstall ksmc -n ksmc        # retire Ksmc, garde les mondes et les réglages
```

Pour **tout effacer définitivement**, mondes et sauvegardes compris, lancer plutôt ces commandes, dans cet ordre :

```bash
kubectl -n ksmc delete mctask,mcsvc --all
helm uninstall ksmc -n ksmc
kubectl delete namespace ksmc
kubectl get crd -o name | grep ksmc.io | xargs kubectl delete
```

### En cas de problème

| Symptôme | À regarder |
|---|---|
| Un service reste en `Pending` | `kubectl -n ksmc describe mcsvc lobby-1` ; souvent plus assez de mémoire sur la machine |
| Un service passe en `Failed` | la même commande donne la raison ; le journal du crash : `ksmc service logs lobby-1 --last-failure` |
| Aucun serveur ne démarre | Ksmc a-t-il été installé avec `minecraft.acceptEula=true` ? |
| « Aucun lobby disponible » en jeu | aucun lobby n'est `Running`, ou la task n'a pas `fallback: {enabled: true}` |
| Connexion `admin` refusée | le mot de passe initial ne sert qu'une fois ; mot de passe oublié : [le réinitialiser](docs/INSTALL.md#mot-de-passe-admin-perdu) |
| `ksmc` ne répond pas | le terminal du `port-forward` est-il encore ouvert ? |
| Autre | `kubectl -n ksmc logs deploy/ksmc-controller --tail=100` |

Pour aller plus loin : [Utilisation](docs/USAGE.md), [CLI](docs/CLI.md), [haute disponibilité](docs/HA.md).

## Documentation

- [Architecture](docs/ARCHITECTURE.md)
- [Installation](docs/INSTALL.md) · [Utilisation](docs/USAGE.md) · [Permissions](docs/PERMISSIONS.md) · [Panneaux](docs/SIGNS.md) · [Sanctions](docs/SANCTIONS.md) · [File d'attente](docs/QUEUE.md) · [Groupes d'amis](docs/PARTY.md) · [Liste des joueurs](docs/TABLIST.md) · [Haute disponibilité](docs/HA.md) · [Multi-cluster](docs/MULTICLUSTER.md)
- [API REST](docs/API.md) · [CLI](docs/CLI.md) · [Messagerie](docs/MESSAGING.md) · [Modules et plugins](docs/MODULES.md) · [Dashboard](docs/DASHBOARD.md) · [Observabilité](docs/OBSERVABILITY.md) · [Performances](docs/PERFORMANCE.md)
- [Tests manuels](docs/TESTING.md) · [Feuille de route](docs/ROADMAP.md)

## Licence

Apache-2.0
