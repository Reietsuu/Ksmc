# Design

## Decisions

1. **Comparer à la dernière complète**, pas à la sauvegarde précédente. Une restauration lit deux fichiers au plus et une archive abîmée n'en
   touche pas d'autre, sauf si c'est la complète. *Écarté* : la chaîne (chaque maillon est indispensable) et les blocs partagés par empreinte
   (des milliers de petits objets sur S3, un ramasse-miettes à écrire).
2. **Le controller compare, le wrapper envoie tout.** Les services déjà démarrés en profitent sans redémarrer. Le volume et S3 sont
   économisés, pas le trafic interne au cluster.
3. **Le nom du fichier porte le lien** : `<id>.<n>-<id de la complète>.zip`. Lister, faire la rotation et supprimer n'ouvrent aucune archive.
   `n` décide de la prochaine complète, même quand la rotation a supprimé les premières.
4. **Empreintes SHA-256 à côté de la complète** (`<id>.sums.json`), calculées après l'envoi, pendant que le serveur a repris ses écritures. Si
   elles manquent, la sauvegarde suivante est complète.
5. **Rien n'est assemblé sur disque** : l'archive entière est recréée en flux. Sa taille n'est donc pas connue d'avance (pas de
   `Content-Length`).
6. **Désactivé par défaut** : une complète abîmée rend inutilisables les incrémentales qui en dépendent, l'administrateur doit le choisir.

## Risks / Trade-offs

- **Fichiers de région** : un bloc modifié recopie tout le fichier `.mca`. Le gain dépend de la part du monde visitée entre deux sauvegardes.
- **Rotation** : une complète reste tant qu'une incrémentale gardée en dépend. Il peut donc rester une sauvegarde de plus que `keep`.
- **Retour à une version antérieure** : elle ne voit pas les incrémentales. Les complètes restent lisibles.
