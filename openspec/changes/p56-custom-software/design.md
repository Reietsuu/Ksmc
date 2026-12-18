# Design

## Résolveur `upload`

- Clé de stockage : `artifacts/upload/<namespace>/<définition>/<version>/server.jar`. Le plan est un `ArtifactPlan.Download`
  dont la clé de cache existe déjà : le cache le sert sans téléchargement. URL fictive `upload://...` (jamais téléchargée :
  le résolveur refuse une version non envoyée avec `VersionNotFoundException`).
- Le résolveur reçoit le stockage à sa construction (résolveur interne du controller, pas un module). Le namespace vient de
  la définition (`metadata.namespace`).
- `latest` = version envoyée la plus récente (date de dépôt). Un nouvel envoi de la même version remplace le JAR pour les
  Pods démarrés ensuite.
- API : `GET /api/v1/software/{ns}/{name}/uploads`, `PUT|DELETE .../uploads/{version}` ; permissions `ksmc.software.read` /
  `ksmc.software.write`, audit. Taille : celle acceptée par le serveur HTTP (pas de limite propre).

## Résolveur `git`

- Paramètres : `url` (requis), `ref` (modèle, défaut `{version}`), `versions` (liste, la première = `latest`),
  `command` (défaut : `sh ./gradlew build -x test --no-daemon` si `gradlew`, sinon `sh ./mvnw -B -DskipTests package` si `mvnw` ; l'image de build n'a que JDK + git),
  `artifact` (glob relatif, défaut `build/libs/*.jar`, le plus gros fichier hors `-sources`/`-javadoc` est gardé),
  `secretRef`, `memory` (limite du Job, défaut `3Gi` ; un fork Paper avec paperweight demande ~6Gi).
- La version demandée reste une version Minecraft (choix de Java inchangé) ; la ref git en dérive par le modèle.
- Le Job réutilise `ArtifactPlan.BuildJob` (image JDK + git) : `javaArgs = -cp <wrapper> io.ksmc.wrapper.GitBuild <url> <ref>
  <command> <artifact>`. `GitBuild` clone (`--depth 1 --branch <ref>`, repli sur un clone complet + checkout pour un commit),
  configure une identité git (paperweight applique des patchs), lance la commande via `sh -c`, copie le JAR dans `out/server.jar`.
- Identifiants : `BuildJobRunner.ensure` reçoit des options (Secret, mémoire) que `ServiceSoftware` lit dans la définition ;
  le Secret est injecté par `secretKeyRef` (`GIT_USERNAME`/`GIT_PASSWORD`) et passé à git par un `GIT_ASKPASS`, jamais en clair
  dans le Job. Le Secret doit être dans le namespace du service.
- Clé de cache par ref (`git/<ns>/<définition>/<ref>/server.zip`) : pas de requête réseau dans le controller. Une branche
  qui avance n'est reconstruite que sur demande : `ksmc software rebuild <nom> <version>` supprime l'artefact, la prochaine
  réconciliation relance le Job. Pour des builds reproductibles, préférer des tags.
- Délai du Job : 1 h comme les autres constructions.
