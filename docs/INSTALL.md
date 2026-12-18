# Installation de Ksmc

## Prérequis

- Un cluster Kubernetes ≥ 1.30 (kind, k3s, GKE, EKS, AKS…) et `kubectl` configuré.
- Helm ≥ 3.14 (Helm 4 supporté).
- Une StorageClass par défaut (pour NATS JetStream, le Template Store et les services statiques).

Pour un cluster de test local : `scripts/tools.sh` installe kind, kubectl et helm dans `.tools/bin`,
puis `scripts/e2e-kind.sh --keep` crée un cluster `ksmc` avec Ksmc installé.

## Installer depuis le dépôt

```bash
git clone https://github.com/Reietsuu/Ksmc.git && cd Ksmc
helm dependency update deploy/helm/ksmc
kubectl create namespace ksmc
helm install ksmc deploy/helm/ksmc -n ksmc
```

Vérifier :

```bash
kubectl -n ksmc get pods                      # ksmc-controller-… et ksmc-nats-0 en Running/Ready
kubectl api-resources --api-group=ksmc.io     # 6 types : mctask, mcgroup, mctpl, mcsvc, mcsw, mcmod
```

## Valeurs principales

| Valeur | Défaut | Rôle |
|---|---|---|
| `controller.image.repository` / `tag` | `ghcr.io/reietsuu/ksmc-controller` / appVersion | Image du controller |
| `controller.resources` | 384Mi → 768Mi | Ressources du controller |
| `controller.logLevel` | `INFO` | Niveau de log |
| `nats.enabled` | `true` | Déployer NATS (JetStream) avec Ksmc |
| `nats.externalUrl` | — | URL d'un NATS existant si `nats.enabled=false` |
| `nats.config.jetstream.fileStore.pvc.size` | `2Gi` | Stockage JetStream |

Exemple avec un NATS existant :

```bash
helm install ksmc deploy/helm/ksmc -n ksmc --set nats.enabled=false --set nats.externalUrl=nats://nats.infra:4222
```

Pour survivre à la panne d'un nœud (deux controllers, NATS en cluster) : [haute disponibilité](HA.md), à choisir de
préférence dès l'installation.

## Mettre à jour

```bash
git pull && helm dependency update deploy/helm/ksmc
kubectl apply --server-side --force-conflicts -f deploy/helm/ksmc/crds/   # Helm n'actualise pas les CRDs
helm upgrade ksmc deploy/helm/ksmc -n ksmc --reset-then-reuse-values      # garde vos réglages
```

Redémarrer ensuite chaque service une fois, proxies compris : ils prennent alors la nouvelle version du bridge.

**Depuis quelle version ?** Toutes, depuis la v0.1.0, sans passer par les versions intermédiaires. Avant chaque nouvelle version, la CI essaie
la mise à jour depuis le dernier correctif de chaque version mineure : comptes, volumes, services statiques et données du controller sont
conservés. Lire quand même les [notes de version](https://github.com/Reietsuu/Ksmc/releases) sautées : elles signalent les changements de
comportement. Revenir à une version antérieure n'est pas pris en charge. Depuis la v0.8.0, sauvegarder avant de mettre à jour :
`ksmc backup create`.

### De la v0.x à la v1.0

Même procédure. Ce qui change pour vos fichiers :

- **Ressources en `ksmc.io/v1`** : remplacer `apiVersion: ksmc.io/v1alpha1` par `apiVersion: ksmc.io/v1` dans vos manifestes, GitOps
  compris (`sed -i 's#ksmc.io/v1alpha1#ksmc.io/v1#' *.yaml`). Le schéma est le même. Les objets déjà dans le cluster passent en `v1`
  sans rien faire. `v1alpha1` reste acceptée en 1.x, avec un avertissement à chaque `kubectl apply`.
- **Plugins, modules et scripts** : rien à changer. À partir de la v1.0, l'API REST `/api/v1`, l'API des modules et l'API des plugins ne
  cassent plus avant une v2 ([règles](COMPATIBILITY.md)).

## Mot de passe admin perdu

Le Secret `ksmc-admin` ne contient que le mot de passe **initial** : dès qu'il a été changé, il est refusé (`InvalidCredentials`).

**Un autre compte a la permission `*`** : `ksmc user passwd admin` suffit.

**Sinon**, avec `kubectl` et `jq`, retirer le compte `admin` puis redémarrer le controller, qui le recrée. Les autres comptes, les
rôles et les jetons d'API sont conservés ; les serveurs de jeu continuent de tourner.

```bash
# copie de secours : elle contient des empreintes de mots de passe, à effacer ensuite
(umask 077; kubectl -n ksmc get secret ksmc-accounts -o yaml > ksmc-accounts.yaml)
kubectl -n ksmc get secret ksmc-accounts -o json \
  | jq '.data["accounts.json"] |= (@base64d | fromjson | del(.users.admin) | tojson | @base64)' | kubectl replace -f -
kubectl -n ksmc rollout restart deploy/ksmc-controller
kubectl -n ksmc rollout status deploy/ksmc-controller
```

Relancer le `port-forward`, coupé par le redémarrage, puis se connecter **tout de suite** avec le mot de passe initial : il est de
nouveau valable, et Ksmc en demande un nouveau.

```bash
kubectl -n ksmc get secret ksmc-admin -o jsonpath='{.data.password}' | base64 -d; echo
ksmc login http://localhost:8080
```

## Désinstaller

```bash
helm uninstall ksmc -n ksmc
```

Les CRDs et les volumes (PVC) des services statiques sont **conservés**. Pour tout supprimer :

```bash
kubectl delete namespace ksmc
kubectl get crd -o name | grep ksmc.io | xargs kubectl delete
```
