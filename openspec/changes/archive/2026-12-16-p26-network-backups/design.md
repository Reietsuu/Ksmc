# Design

1. **Une archive par sauvegarde**, dans `backups/_network/` : la copie S3 existante (p25) la prend en charge sans rien ajouter. `_network`
   ne peut pas être un namespace Kubernetes.
2. **Restauration au démarrage du controller**, avant l'ouverture du stockage et des modules : remplacer les fichiers sous un module actif
   mélangerait l'ancien et le nouveau. L'archive est d'abord extraite et vérifiée à côté ; une restauration interrompue reprend.
3. **L'état remplacé est toujours sauvegardé avant**, pour pouvoir revenir en arrière. Si cette sauvegarde échoue, rien n'est restauré.
4. **Ressources** : le `spec` de celles qui existent est remplacé, les absentes sont créées, les autres sont laissées. Celles de Helm ne sont
   jamais créées : Helm refuserait ensuite de les gérer. Les services ne sont pas sauvegardés, leurs tasks les recréent.
5. **Permission à part, réservée aux administrateurs** : l'archive contient les secrets des templates et les données de tout le réseau.

## Limites
- Non inclus : comptes et jetons du dashboard, Secrets Kubernetes, journal d'audit, valeurs du chart.
- Deux fois la taille des templates est nécessaire sur le volume pendant une restauration, en plus de la sauvegarde de l'état actuel.
