# Design

1. **Le mod de test est compilé comme le bridge**, contre la même version, puis lancé sur toutes : il voit les mêmes incompatibilités.
   Ses sources sont dans `src/servertest` des bridges ; il n'est ni publié ni copié dans l'image du controller.
2. **Versions et téléchargements par le code du controller** (`FabricMetaResolver`, `NeoForgeInstallerResolver`, `ModrinthMods`) : les essais
   lancent ce que « latest » donnerait en production. D'où la dépendance de test de `ksmc-e2e` vers `ksmc-controller` ; aucune bibliothèque nouvelle.
3. **NATS seul, pas de cluster** : le test publie les données signées à la place du controller. Plus rapide que kind, et lancé avant lui
   pour qu'une incompatibilité se voie tôt.
4. **Dernière version stable : bloquante. Bêta de NeoForge : avertissement**, car une bêta peut être cassée sans que Ksmc y soit pour rien.
5. **Dans `scripts/e2e-kind.sh`** et non dans un job à part : le fichier GitHub Actions ne change pas.

## Risques
- La CI peut devenir rouge sans changement de code, à la sortie d'une version de Minecraft. C'est le but, et c'est déjà le cas de la suite kind.
- Téléchargements refusés (Maven, Mojang) : trois essais pour les fichiers et l'installeur ; sinon `gh run rerun <id> --failed`.
- De faux joueurs ne remplacent pas un vrai client Minecraft.
