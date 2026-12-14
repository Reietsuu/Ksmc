# Design

## Context

Le wrapper sait déjà archiver le dossier du serveur et l'envoyer au controller (`ksmc:deploy`). Le controller a un
stockage de fichiers remplaçable (`ArtifactStorage`, PVC par défaut), un analyseur cron (règles `schedule`) et une
API interne où chaque Pod est authentifié. Les services statiques n'appliquent leurs templates qu'une fois.

## Goals / Non-Goals

**Goals :** sauvegarder sans arrêter le serveur, avec un monde cohérent ; ne jamais enregistrer une archive tronquée ;
restaurer sans perdre la sauvegarde ni laisser un service à moitié restauré.
**Non-Goals :** snapshots CSI, incrémental, bases externes.

## Decisions

1. **Planification dans le controller, pas de CRD ni de CronJob.** La ROADMAP prévoyait « CRD + CronJob ». Un CronJob
   devrait monter un volume `ReadWriteOnce` déjà pris (même nœud imposé), sans pouvoir demander au serveur d'écrire
   son monde. `spec.backup` sur la task suffit : un tour toutes les 20 s compare la dernière occurrence du cron au tour
   précédent. Au démarrage du controller, une occurrence manquée est rattrapée seulement si le service a déjà une
   sauvegarde planifiée plus ancienne (activer `backup` ne déclenche donc rien avant l'heure prévue).
2. **`backup` n'entre pas dans `CloudServiceSpec`** ni dans le hash de configuration : changer l'horaire ne redémarre
   aucun service. Les exclusions voyagent dans la commande.
3. **Commande `ksmc:backup {"id","excludes"}`** sur NATS, acceptée ou refusée tout de suite (`error: …`), exécutée en
   arrière-plan. Une sauvegarde à la fois par service, deux planifiées à la fois par controller.
4. **Cohérence** : pour un serveur (pas un proxy), `save-off`, `save-all flush`, attente que les fichiers ne changent
   plus (3 s stables, 60 s au plus), archive, puis toujours `save-on`. Le wrapper ne lit pas la console, d'où l'attente
   sur les fichiers. Si le serveur reçoit sa commande d'arrêt entre-temps, `save-on` passe devant : les très vieilles
   versions n'écrivent pas leur monde à l'arrêt après `save-off`. Un fichier disparu pendant l'archive est ignoré.
5. **Envoi en flux (chunked)**, sans copie sur le volume du service, souvent trop petit pour en contenir deux. Sur
   erreur, la connexion est coupée sans le bloc final : le controller voit une erreur et n'enregistre rien (écriture
   atomique de `ArtifactStorage`). Les écritures inachevées à l'arrêt du controller sont effacées à son démarrage.
6. **Le controller n'accepte que la sauvegarde qu'il a demandée**, une seule fois : un serveur compromis ne peut ni
   remplir le stockage ni réécrire ses anciennes sauvegardes. Conséquence : une sauvegarde en cours est perdue si le
   controller redémarre ; elle est rattrapée par la règle du point 1. Délais : 5 min pour commencer
   l'envoi (un ancien wrapper ne bloque pas la file), 2 h au total. Une planifiée impossible (service qui redémarre, NATS
   coupé) est retentée pendant 15 min avant d'être signalée en échec.
7. **Clés** `backups/<ns>/<service>/<aaaammjj-hhmmss>[-manual].zip` (UTC). La liste vient du stockage, sans base
   annexe. La rétention (`keep`, 7 par défaut) ne compte et ne supprime que les planifiées, après une réussite ; les
   manuelles restent jusqu'à leur suppression. Supprimer un service conserve ses sauvegardes, comme son volume.
8. **Toujours exclus** : `.ksmc/`, et à la racine `logs/`, `cache/`, `libraries/`, `versions/` (recréés par le serveur ou le
   logiciel), en plus de `excludes`.
9. **Restauration par annotation** `ksmc.io/restore-backup: <id>@<horodatage>` sur le `CloudService`, puis suppression du
   Pod. Le manifest porte alors `restore`. Le wrapper, avant d'installer le logiciel : télécharge l'archive et la
   vérifie, vide le dossier sauf `.ksmc/` et les motifs exclus, extrait, écrit `.ksmc/restored`, prévient le
   controller qui retire l'annotation. Interruption avant le marqueur : la restauration recommence au démarrage
   suivant. Marqueur déjà égal : rien n'est refait. Service arrêté : appliquée au prochain démarrage. Une sauvegarde
   visée par une restauration en attente ne peut pas être supprimée (409). La rétention l'épargne aussi.
10. **Permissions** : liste avec `ksmc.service.read` ; créer, télécharger, restaurer et supprimer avec la nouvelle
    `ksmc.service.backup`. Le rôle `operator` existant (`ksmc.service.*`) l'a sans migration. Le téléchargement n'est pas
    ouvert aux lecteurs : l'archive contient le secret de forwarding et les mots de passe des plugins.

## Risks / Trade-offs

- Le stockage du controller se remplit : documenter la taille du PVC (`keep` × taille des services). Un échec d'écriture
  donne un événement `BackupFailed` et ne touche pas aux anciennes sauvegardes.
- Sauvegardes sur le même cluster que les données : documenter le téléchargement régulier ou un `ArtifactStorage` distant.
- Wrapper antérieur : il transmet `ksmc:backup` à la console (commande inconnue, sans effet) ; la sauvegarde expire.
