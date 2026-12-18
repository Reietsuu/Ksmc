# Haute disponibilité

Par défaut, Ksmc tourne avec un controller et un serveur NATS. S'ils tombent, les joueurs déjà connectés restent en jeu,
mais plus rien ne démarre ni ne s'administre avant leur retour. Pour couvrir la panne d'un nœud :

| Élément | Par défaut | Haute disponibilité |
|---|---|---|
| Controller | 1 | 2 (un actif, un en attente) |
| Volume du controller | `ReadWriteOnce` | `ReadWriteMany` (NFS, Longhorn, CephFS…) |
| NATS | 1 serveur | cluster de 3 serveurs |

## Installer

```bash
helm install ksmc <chart> -n ksmc --create-namespace -f values-ha.yaml \
  --set storage.storageClassName=<classe ReadWriteMany> --set minecraft.acceptEula=true
```

[`values-ha.yaml`](../deploy/helm/ksmc/values-ha.yaml) est inclus dans le chart. Il faut au moins trois nœuds pour que les
trois NATS soient séparés, et des horloges synchronisées (NTP), car le verrou repose sur des dates.

## Comment la bascule fonctionne

- Le controller actif tient un verrou Kubernetes (Lease `ksmc-controller`) et porte le label `ksmc.io/leader=true`, que le
  Service suit. Les autres ne font que répondre aux sondes de santé.
- **Arrêt normal** (mise à jour, vidage d'un nœud) : le verrou est rendu, le remplaçant démarre dans les secondes qui suivent.
- **Panne brutale** : le remplaçant attend l'expiration du verrou (15 s), puis démarre.
- Un actif qui n'arrive plus à renouveler son verrou s'arrête aussitôt : il n'y a jamais deux actifs.

```bash
kubectl -n ksmc get lease ksmc-controller              # actif actuel (HOLDER)
kubectl -n ksmc get pod -l ksmc.io/leader=true         # son Pod
kubectl -n ksmc logs -l ksmc.io/leader=true -f         # ses logs
```

Pendant la bascule, les parties continuent. Sont interrompus, comme lors d'un redémarrage : consoles et flux d'événements
ouverts (le dashboard se reconnecte), sauvegarde en cours, envois de fichiers. Un serveur qui démarre à ce moment attend
le nouvel actif.

## Passer une installation existante en haute disponibilité

1. **Mettre d'abord Ksmc à jour avec un seul réplica.** Les versions jusqu'à la 0.3 ignorent le verrou : passer à deux réplicas
   dans la même mise à jour ferait tourner deux controllers actifs un court moment.
2. **Volume** : le mode d'accès d'un volume existant ne se change pas. Créer un PersistentVolumeClaim `ReadWriteMany`, arrêter
   le controller (`kubectl scale deploy/ksmc-controller --replicas=0`), copier le contenu de `ksmc-data` avec un Pod qui
   monte les deux volumes, puis mettre à jour avec `storage.existingClaim=<nouveau>` et `controller.replicas=2`. L'ancien
   volume est conservé.
3. **NATS** : un serveur seul ne transmet pas ses données au cluster qu'on active ensuite. Ksmc recrée ses streams et
   buckets, mais l'historique des événements et **les données que les modules et plugins gardent dans NATS sont perdus**. Le
   faire pendant une maintenance, puis redémarrer les services.

## Controllers actifs en parallèle

Pour les grands réseaux, des **workers** se partagent les réconciliations avec le controller actif :

```yaml
controller:
  replicas: 2        # coordinateur : un actif, un remplaçant (inchangé)
  workers: 2         # se partagent services, tasks, groupes et définitions de logiciels avec l'actif
storage:
  accessMode: ReadWriteMany   # ou storage.s3 : les workers lisent les mêmes artefacts
```

- Chaque controller (l'actif et chaque worker) tient un Lease `ksmc-member-<pod>`. Une ressource revient au membre qui obtient le
  meilleur score par hachage de rendez-vous de son type et de son nom. Tous les membres font le même calcul, sans échange.
- Un worker qui démarre observe 10 s avant de prendre sa part. S'il s'arrête normalement, sa part est reprise aussitôt ; s'il tombe
  en panne, à l'expiration de son Lease (15 s). Il ne reprend ensuite que sa propre part : rien n'est redistribué ailleurs.
- **Restent au controller actif** : API et dashboard, modules, sauvegardes et leur planification, registre des joueurs, connexions
  NATS des services, envoi des manifestes aux services.
- Si un module fournit une extension qui agit sur les services (`ServicePodCustomizer`, `ScalingStrategy`, `TemplateSourceProvider`,
  `SoftwareResolver`), le controller actif reprend toutes les ressources : les workers ne chargent pas les modules.

```bash
kubectl -n ksmc get lease -l ksmc.io/member=true          # membres vivants
kubectl -n ksmc logs deploy/ksmc-controller-worker -f     # réconciliations d'un worker
```

## Limites

- Avec un volume `ReadWriteOnce`, deux réplicas ne protègent que d'une panne du processus, pas de celle du nœud (le chart
  l'affiche à l'installation).
- Sans workers, un seul controller travaille à la fois : ajouter des réplicas du controller n'augmente pas la capacité.
- Les [sauvegardes](USAGE.md#sauvegardes) restent dans le cluster : la haute disponibilité ne les remplace pas.
- Avec un NATS externe en cluster, indiquer sa taille dans `nats.externalReplicas`.
