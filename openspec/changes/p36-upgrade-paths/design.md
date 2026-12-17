# Design

## Decisions

1. **Versions testées déduites des tags** : le plus grand correctif de chaque version mineure. Une nouvelle version s'ajoute d'elle-même.
2. **Workflow séparé** (`upgrades.yml`), une tâche par version en parallèle. Il tourne sur les PR qui touchent au chart, aux CRDs ou au script
   de test. Une PR de version modifie toujours `Chart.yaml` : aucune version ne sort donc sans cet essai. *Écarté* : le lancer sur chaque PR,
   neuf clusters de plus pour des changements sans rapport. La CI habituelle garde la mise à jour depuis la version précédente.
3. **Mise à jour directe**, sans passer par les versions intermédiaires : c'est ce que fait un utilisateur en retard.
4. **Une version qui ne peut pas être mise à jour directement** est corrigée si possible ; sinon elle est documentée avec l'étape intermédiaire.

## Résultat

Premier essai, le 2026-12-17 : la mise à jour directe réussit depuis les neuf versions mineures, v0.1.0 comprise. Aucune étape propre à une
version n'est nécessaire.

## Risks / Trade-offs

- **Logiciels `latest`** : une ancienne version télécharge le Velocity du jour. Un échec peut venir de là et non de Ksmc.
