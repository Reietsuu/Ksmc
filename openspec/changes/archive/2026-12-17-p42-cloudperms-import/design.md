# Design

## Decisions

1. **Format lu dans le code de CloudNet** 3.4.5 et 4.0.0-RC10, les dernières versions consultées qui ont ces classes. Les deux ont les mêmes
   champs.
2. **Fichier donné par l'administrateur**, pas de connexion à la base de CloudNet : elle peut être H2, MySQL ou MongoDB, et il faudrait leurs
   pilotes.
3. **Joueurs cherchés dans tout le JSON**, quel que soit l'outil d'export.
4. **Base commune avec l'import LuckPerms** : fusion, compte rendu et avertissements identiques.

## Risks / Trade-offs

- Pas essayé avec les données d'un vrai réseau : annoncé comme expérimental, avec un aperçu.
- CloudNet départage les entrées par `potency`, Ksmc par précision : signalé quand le fichier contient des interdictions.
- Le groupe par défaut de CloudNet ne vaut que pour les joueurs sans groupe : signalé.
