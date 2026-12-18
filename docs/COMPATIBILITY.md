# Compatibilité

À partir de la v1.0.0, une version `1.x` ne casse rien de ce qui suit. Un changement incompatible attend une v2, après au moins une
version `1.x` où l'ancienne forme est dépréciée (signalée dans les notes de version et, pour Kubernetes, par un avertissement).

| Surface | Ce qui est figé | Vérifié par |
|---|---|---|
| Ressources Kubernetes `ksmc.io/v1` | noms, champs et sens des champs ; un champ peut s'ajouter, avec une valeur par défaut qui garde le comportement | `checkCrds`, test de montée de version |
| API REST `/api/v1` | les opérations de [`api/rest-v1.txt`](../api/rest-v1.txt), leurs paramètres et les champs des réponses ; des champs peuvent s'ajouter | `OpenApiDocsTest` |
| API des modules (`ksmc-api`) | types et membres publics de [`api/ksmc-api.api`](../api/ksmc-api.api) | `apiCheck` |
| Messages (`ksmc-wire`) | types et champs de [`api/ksmc-wire.api`](../api/ksmc-wire.api) ; un champ inconnu est ignoré à la lecture | `apiCheck` |
| API des plugins (`ksmc-plugin-api`, Java 8) | types et membres publics de [`api/ksmc-plugin-api.api`](../api/ksmc-plugin-api.api) | `apiCheck` |
| Chart Helm | noms des valeurs ; une valeur peut s'ajouter | relecture |
| CLI `ksmc` | commandes et options ; la sortie `-o json` suit l'API REST | relecture |

Pas figés : la sortie en tableau de la CLI, le dashboard, les logs, les métriques marquées expérimentales, les classes internes du controller
et des bridges, et tout ce qui est marqué « expérimental » dans la documentation.

## Changer une API figée

- Ajouter : `./gradlew apiDump` (ou ajouter la ligne dans `api/rest-v1.txt`), commiter le fichier ; la différence se relit dans la PR.
- Retirer ou modifier : interdit en `1.x`. Ajouter la nouvelle forme à côté, marquer l'ancienne `@Deprecated` (et `deprecated` dans la doc
  ou l'OpenAPI), la retirer en v2.
- `ksmc.io/v1alpha1` reste servie en `1.x` (même schéma que `v1`, dépréciée).
