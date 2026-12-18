# Design

## Decisions

1. **Outil maison par réflexion** plutôt que japicmp ou revapi : pas de dépendance nouvelle, pas d'artefact de référence à télécharger.
   Le fichier commité est la référence, et sa différence se relit dans la PR (même principe que `checkCrds`).
2. **Ligne = type + signature générique** (`toGenericString`) : un changement de type de paramètre ou de retour apparaît comme un retrait
   plus un ajout. Les membres protégés comptent seulement pour les classes extensibles.
3. **Toute différence fait échouer `check`** : un ajout aussi, pour que le fichier reste à jour ; le message sépare l'incompatible du compatible.
4. **REST** : liste `MÉTHODE chemin` tirée de l'OpenAPI ; le test existant vérifie déjà que chaque opération documentée est une vraie route.
5. **Hors périmètre** : compatibilité des champs JSON des réponses REST (couverte par les classes de `ksmc-wire` et la relecture).
