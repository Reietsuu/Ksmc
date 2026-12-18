# Plusieurs clusters pour un même réseau

Un réseau peut s'étendre sur plusieurs clusters Kubernetes, par exemple pour rapprocher des serveurs de joueurs d'une autre région
ou ajouter de la capacité sans agrandir le premier cluster. Les joueurs passent d'un serveur à l'autre comme dans un seul cluster.

| | Cluster principal | Cluster membre |
|---|---|---|
| NATS | le sien, ouvert aux membres | celui du principal |
| Tasks, services, sauvegardes de services | les siens | les siens |
| API et dashboard | ses ressources, joueurs de tout le réseau | ses ressources, joueurs de tout le réseau |
| Modules, registre des joueurs, authentification NATS des services | oui | non (faits par le principal) |

## Prérequis

- **Adresses des Pods joignables d'un cluster à l'autre** : un proxy envoie les joueurs à l'adresse du Pod du serveur. C'est le cas
  dans un même réseau cloud avec des Pods en adresses du VPC (EKS, GKE en mode VPC natif, AKS avec Azure CNI), ou avec Cilium
  ClusterMesh ou Submariner. Les plages d'adresses des Pods ne doivent pas se chevaucher.
- **Même namespace** dans tous les clusters (ex. `ksmc`) : il fait partie des sujets NATS du réseau.
- **Noms de tasks et de services uniques dans tout le réseau.** Deux clusters ne doivent pas avoir chacun une task `lobby`.
- Recommandé : les **templates sur le même bucket S3** ([stockage S3](USAGE.md#stockage-s3)) pour que tous les clusters aient les
  mêmes fichiers.

## Installer

**1. Cluster principal** : installation habituelle, avec un nom de cluster et NATS ouvert aux membres. Protéger cet accès par TLS ou par
le réseau : seuls les controllers ont un mot de passe, les services sont reconnus par le jeton de leur Pod.

```yaml
# principal.yaml
cluster: {name: eu-west, role: primary}
nats:
  service:
    merge: {spec: {type: LoadBalancer}}
```

**2. Copier deux Secrets du principal vers chaque membre**, dans le même namespace : `ksmc-nats-auth` (mot de passe du controller) et
`ksmc-signing-key` (signature des événements et du registre des joueurs).

```bash
for s in ksmc-nats-auth ksmc-signing-key; do
  kubectl --context principal -n ksmc get secret $s -o yaml | grep -v '^\s*\(uid\|resourceVersion\|creationTimestamp\):' \
    | kubectl --context membre -n ksmc apply -f -
done
```

**3. Cluster membre** :

```yaml
# membre.yaml
cluster: {name: eu-north, role: member}
nats:
  enabled: false
  externalUrl: nats://nats.eu-west.example.com:4222   # adresse du NATS du principal (tls:// avec TLS)
  externalAuth: {controllerUser: controller}
```

```bash
helm install ksmc <chart> -n ksmc --create-namespace -f membre.yaml --set minecraft.acceptEula=true
kubectl --context principal -n ksmc logs deploy/ksmc-controller | grep "Cluster"   # le membre s'est annoncé
```

## Comment ça marche

- Le controller d'un membre se connecte au NATS du principal et s'annonce dans le bucket `clusters` avec l'émetteur des jetons de
  son cluster.
- Un service du membre se connecte au NATS du principal avec le jeton de son Pod. Le principal reconnaît l'émetteur et demande au
  controller du membre de vérifier le jeton (TokenReview dans le membre). Il accorde ensuite au service ses seuls sujets.
- Chaque controller publie et met à jour l'état de ses propres services ; les proxies de tous les clusters voient tous les serveurs.

## Limites

- Si le cluster principal ou son NATS tombe, les parties continuent, mais plus aucun service ne démarre dans aucun cluster.
- Les modules tournent sur le principal ; un `KsmcModule` créé dans un membre est ignoré.
- Les joueurs Bedrock et le répartiteur de proxies fonctionnent cluster par cluster.
