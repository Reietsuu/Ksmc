# Essais automatiques sur de vrais serveurs moddés

## Why
Minecraft 26.4 a changé ses commandes et le bridge faisait planter Fabric ; sur NeoForge 26.4 (bêta), la v0.6.1 cassait toutes les
commandes sans qu'aucun test ne le voie. Les essais sur de vrais serveurs Fabric et NeoForge étaient lancés à la main.

## What Changes
- Un mod de test contrôle le bridge dans un vrai serveur, avec de faux joueurs (permissions, commandes, `/execute`, mute, `/reload`).
- La suite tourne sur chaque version annoncée (26.1, 26.2, 26.3) et sur la dernière publiée, pour Fabric et NeoForge.
- Elle est lancée par `scripts/e2e-kind.sh`, donc par la CI, avant la création du cluster ; seule : `./gradlew :ksmc-e2e:moddedTest`.
- Correction : la v0.7.0 fait planter NeoForge 26.1 et 26.2 au démarrage (classe de configuration renommée en 26.3), trouvé par ces essais.

## Capabilities
### Modified Capabilities
- `delivery-pipeline` : essais des bridges moddés sur de vrais serveurs.

## Impact
`ksmc-bridge-fabric`, `ksmc-bridge-neoforge`, `ksmc-bridge-vanilla` (sources de test), `ksmc-e2e`, `scripts/e2e-kind.sh`. Rien d'autre ne change dans
les fichiers livrés que cette correction. Le job E2E dure quelques minutes de plus.
