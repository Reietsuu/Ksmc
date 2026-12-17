# Design

## Decisions

1. **Ressource générique** : `VolumeSnapshot` (`snapshot.storage.k8s.io/v1`) par `GenericKubernetesResource`, sans le client fabric8
   des snapshots (pas de dépendance nouvelle). Sans les CRD dans le cluster, la prise échoue avec un événement `VolumeSnapshotFailed`.
2. **Écritures suspendues** : `ksmc:freeze <s>` lance `save-off` + `save-all flush` et attend que les fichiers ne bougent plus (même
   méthode que les sauvegardes à chaud) ; le controller interroge `ksmc:freeze-ready` (la requête NATS expire en 5 s), crée le snapshot,
   attend `status.creationTime` (le stockage a figé les données) puis envoie `ksmc:thaw`. Le wrapper reprend seul après 180 s :
   un controller qui disparaît ne laisse pas le serveur sans sauvegarde.
3. **Wrapper ancien** (avant cette version) : il passe `ksmc:freeze` à la console comme une commande inconnue et répond « ok » ;
   le snapshot est alors pris sans suspension, cohérent comme après une coupure de courant.
4. **Restauration** par une annotation `ksmc.io/restore-snapshot = <snapshot>@<millis>` : le reconciler arrête le Pod, supprime le PVC,
   le recrée avec `dataSource` = le snapshot (taille au moins `restoreSize`) et la même valeur en annotation, retire la demande, puis
   reprend le démarrage normal. Chaque étape est idempotente : un controller redémarré reprend où il en était.
5. **Rétention** : seuls les snapshots planifiés comptent (`keep`, défaut `backup.keep`) ; les manuels restent. Les snapshots ne sont pas
   possédés par le service : ils survivent à sa suppression, comme les archives.
6. **Prise manuelle en arrière-plan** (jusqu'à ~2 min) : l'API répond 202, le résultat va dans les événements du service et l'audit.

## Risks / Trade-offs

- Pas de copie hors du cluster : un snapshot dépend du stockage qui l'a pris (les archives copiées sur S3 restent pour ça).
- L'essai en CI utilise csi-driver-host-path, pas un stockage de production.
