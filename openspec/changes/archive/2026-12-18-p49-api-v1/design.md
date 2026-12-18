# Design

## Decisions

1. **Même schéma, pas de webhook** : `v1alpha1` est une copie de `v1` dans chaque CRD. Avec la stratégie de conversion `None`, l'API Kubernetes
   ne change que `apiVersion`. Un webhook de conversion (certificats, disponibilité) n'apporterait rien tant que les schémas sont identiques.
2. **`v1` stockée** : les objets existants restent écrits en `v1alpha1` dans etcd jusqu'à leur prochaine modification ; c'est sans effet
   (lecture convertie). `status.storedVersions` garde `v1alpha1` : ne pas la retirer de la CRD tant que des objets peuvent y être stockés.
3. **Avertissement** : `deprecated: true` et `deprecationWarning` sur `v1alpha1` ; kubectl l'affiche à chaque usage.
4. **Ordre de mise à jour** inchangé : appliquer les CRDs, puis le chart (dont les modèles utilisent désormais `v1`).
5. Le test de montée de version crée ses objets en `v1alpha1` avec l'ancien chart, puis les lit en `v1` après la mise à jour.

## Risks / Trade-offs

- Un chart v1.0.0 installé sans appliquer d'abord les CRDs échoue (`no matches for kind ... in version ksmc.io/v1`) : écrit en tête des notes.
- Retirer `v1alpha1` (v2 ou plus tard) demandera une migration des objets stockés.
