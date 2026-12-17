# Design

## Decisions

1. **Même interface** : `S3ArtifactStorage` (client S3 maison, signature v4, déjà utilisé pour la copie des sauvegardes) remplace
   `FileArtifactStorage` derrière `ArtifactStorage`. Aucune dépendance nouvelle.
2. **Le volume reste** : les modules intégrés (permissions, sanctions, party, signs) écrivent dans leur dossier de données. Les déplacer
   changerait l'API des modules : hors de ce change. La feuille de route le dit (« le volume reste pour les données des modules »).
3. **Migration au démarrage**, après l'élection du controller actif : `templates/` du volume remplace celui du bucket puis est supprimé.
   Le même chemin sert à la restauration du réseau : elle remet les templates sur le volume (comme avant), et le démarrage qui suit les renvoie.
   Interrompue, la migration recommence (le dossier n'est supprimé qu'à la fin).
4. **Sauvegardes** recopiées en arrière-plan (elles peuvent être grosses), chaque fichier supprimé du volume une fois copié.
   Le cache des logiciels n'est pas recopié : il se retélécharge.
5. **E2E avec SeaweedFS** (4.58) : MinIO ne publie plus d'images sur Docker Hub.

## Risks / Trade-offs

- Chaque démarrage de service lit ses templates et son logiciel depuis le bucket, à travers le controller : la latence du bucket compte.
- Pas de retour automatique vers le volume.
