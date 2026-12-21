# Handoff (état de reprise)

Dernière mise à jour : 2026-12-21

## Où en est le projet

- **v1.2.0** (2026-12-21) : p58 `/hub`, `/lobby`, `/l`, mergé (#115) et archivé. Commande dans les bridges Velocity et BungeeCord, logique
  dans `KsmcBridge.hub`, noms réglables (`ksmc.hub.commands`). Reste au propriétaire : mettre à jour son réseau et l'essayer depuis une partie.
- CI : `reseau` peut expirer sur « lobby Running » (Spigot 1.8.8 jamais prêt, vu une fois le 2026-12-21, passé en relance).

- **v1.1.0** publiée le 2026-12-20 à la demande du propriétaire, avant la v1.0.0 finale. Les essais réels et le mois sur un
  vrai réseau se font sur la v1.1.0 (correctifs en `1.1.x`, depuis `main`) ; `release/1.0` n'est plus nécessaire sauf demande.

- **p57 client Java de l'API REST** (demandé le 2026-12-19) : mergé (#111) et archivé. Module `ksmc-client` (Java 8, Gson),
  toutes les opérations de `api/rest-v1.txt` (test de couverture), e2e `KsmcClientE2eTest` (partie `procedures`). Rejoint la
  v1.1.0. L'étape HA de `procedures` a échoué une fois (2e replica pas prête à temps) puis passé en relance : passager.
  Correctif (2026-12-20, `fix/client-gson-2-2-4`) : le client se limite à l'API de Gson 2.2.4 (Spigot 1.8.8 la charge avant
  celle du plugin) ; `compileAgainstOldestGson` et `testWithOldestGson` le vérifient dans `check`.
- Machine du propriétaire (2026-12-19) : module `signs` activé (révision Helm 6), mot de passe admin changé par le
  propriétaire, accès au dashboard depuis son PC par tunnel SSH (`ssh -N -L 18080:localhost:8080`).

- **p55 et p56** mergés (#102, #109) et archivés. Tous les objectifs de la v1.1.0 sont faits ; elle sort après la v1.0.0 finale.
  À essayer par le propriétaire : un vrai fork Paper (paperweight, ~6Gi) depuis git.

- **v0.12.0** publiée le 2026-12-18 (tag sur d365548). Dans `main` ensuite : p49 `ksmc.io/v1` (#85), p50 API figées (#86),
  p51 répartiteur `expose.gateway` (#88). Changes p49 à p51 à archiver dans la préparation de la v1.0.0.
- **Merges et versions automatiques** depuis le 2026-12-18 (accord du propriétaire) : merger une PR dès que sa CI est entièrement verte,
  publier une version quand ses objectifs sont mergés. Jamais de force push ni de merge en rouge.
- **v1.0.0-rc.1** publiée le 2026-12-18 en pré-version (tag sur 813a5a7) : à faire tourner un mois sur un vrai réseau ; bug bloquant →
  correctif puis `rc.2`, sinon v1.0.0 à l'identique.
- **v1.1.0** en cours dans `main` : p53 controllers actifs en parallèle (#94, `controller.workers`), p54 multi-cluster (#96,
  `cluster.*`, `docs/MULTICLUSTER.md`). Faits et archivés (essai de charge avec un worker, joueur entre clusters en e2e). Reste : v1.1.0 après la v1.0.0 finale.
- CI : miroir Maven Central de Google (`KSMC_MAVEN_MIRROR`, #93) contre les 429.
- **Série 1.0 sur `release/1.0`** (créée depuis le tag rc.1 ; `main` porte la v1.1.0). Publiées : rc.2 (#100 répartiteur et
  version des bridges), rc.3 (**défectueuse** : bridges non fournis, nom de jar avec `-rc`), rc.4 (#105, renommage par la version
  exacte, `installDist` vérifie les bridges, CI en `-PksmcVersion=0.0.0-rc.0`). Un correctif 1.0 : PR vers `main`, puis cherry-pick
  sur `release/1.0`, tag sur `release/1.0`.
- Machine du propriétaire : rc.4 dans k3s (`/home/Ksmc-1.0.0`, README sur place), relais haproxy `ksmc-haproxy` pour l'IP des joueurs.
- v1.1.0 dans `main` : p53 workers, p54 multi-cluster, p55 répartiteur `hostPort` + anti-DDoS `shield` (#102, à archiver).
- **v1.0.0** : restent les objectifs qui demandent le propriétaire (imports avec de vraies données, essais réels, un mois sur un vrai
  réseau). Échecs passagers fréquents de Maven Central (429) : relancer le job (`gh run rerun <id> --failed`).
- **À essayer par le propriétaire** (il préviendra ; ne pas relancer) :
  - client Java récent : liste Tab du réseau, tableau des scores, skin des PNJ, blocs derrière les panneaux (v0.11.0) ;
  - client Java récent : clic sur un panneau, permissions et mute sur Paper, transfert de joueurs entre proxies (1.20.5+) ;
  - client Bedrock ; connexion SSO dans un navigateur ; sauvegarde vers un vrai compte S3 ;
  - import d'un vrai `/lp export`, puis retirer la mention « expérimental » de `docs/PERMISSIONS.md`.
  - v0.12.0 : client Bedrock sur plusieurs proxies (NodePort + pare-feu UDP 30000-32767), serveur Sponge derrière Velocity.
- **Plus tard, sur une branche dédiée** (décision du propriétaire) : OpenSpec 1.14.1 → 2.x.

## CI et publication

- Une branche `feat/` ou `fix/` n'a de CI qu'avec une PR ouverte.
- E2E en cinq parties parallèles (`scripts/e2e-kind.sh --part`). Un nouveau scénario va dans `scenarios` ; si elle devient trop longue, en
  nommer dans une autre partie, en tête du script. Sans `--part`, le script lance tout.
- Cache GitHub limité à 10 Go ; plein, il perd les dépendances et Maven Central répond 429. Seuls `build` et `E2E (scenarios)` y écrivent
  leur copie. Si un 429 persiste : `gh run rerun <id> --failed`.
- La partie `modded` essaie les dernières versions de Minecraft : elle peut devenir rouge à la sortie d'une version, sans changement du code.
- `gradle/actions` reste en v5 : le cache de la v6 est un composant propriétaire soumis aux conditions de Gradle.
- GitHub Packages refuse de remplacer un fichier. `publishToGitHubPackages` reprend un envoi coupé : `gh run rerun <id> --failed` suffit.
- La v0.6.0 est incomplète (pas de Maven) et la v0.7.0 fait planter NeoForge 26.1 et 26.2 : utiliser la v0.6.1 et la v0.7.1.

## Pièges du code

- Partie `procedures` de la CI : `e2e-keda.sh` (installe KEDA), `e2e-snapshots.sh` (csi-driver-host-path), `e2e-s3-storage.sh`
  (SeaweedFS ; MinIO ne publie plus d'images sur Docker Hub, et le script fait un `helm upgrade` du controller vers le bucket).
- `ksmc:freeze` du wrapper : la requête NATS expire en 5 s, d'où l'interrogation `ksmc:freeze-ready` ; reprise seule après 180 s.

- Minecraft 26.4 a refondu les commandes (`Commands.getDispatcher()` supprimé) : un bridge compilé contre 26.3 doit attraper aussi
  `LinkageError`. NeoForge 26.4 (bêta) : `CommandEvent.getParseResults()` a changé de type.
- Interdire l'écriture d'un bucket NATS ne suffit pas (relais JetStream), d'où `SignedValue` ; un channel ne prouve pas son émetteur, d'où
  `ModuleContext.serviceRequests`. Identité par service : `docs/MESSAGING.md`, section Sécurité.
- `service.deleted` vient d'un informer sans finalizer : une suppression faite controller arrêté n'est pas publiée.
- E2E Velocity : le limiteur de connexions (3 s par IP) refuse deux connexions rapprochées via port-forward.
- Dashboard : `./gradlew build` lance `npm ci`, le build et les tests (npm du système). Essai sans cluster : `vite preview` et Playwright
  avec `page.route`/`page.routeWebSocket`.

## Pièges connus de la machine de dev

- **Docker** : `celestin` est dans le groupe `docker` mais une session ouverte avant l'ajout ne l'a pas : lancer
  les tests Testcontainers avec `sg docker -c "./gradlew --no-daemon … -q"`.
- **`openspec archive`** écrit `TBD - created by archiving…` dans le `## Purpose` d'une spec nouvelle : la CI
  (`validate --all --strict`) refuse ; écrire le Purpose avant de pousser.
- Pas de `git push --force` (refusé) : après une divergence, fusionner `main` dans la branche plutôt que rebaser.

- **E2E en local** : autorisé par le propriétaire depuis le 2026-12-14 (RAM et disque libérés), à condition de vérifier
  `free -m`/`df -h /`, de plafonner le nœud kind et de supprimer le cluster ensuite : le 2026-10-19 l'e2e avait saturé la
  machine. Réussi en local le 2026-12-14 (28 min). Exige `sysctl -w fs.inotify.max_user_instances=1024` (128 par défaut,
  100 déjà pris par root : les volumes ne sont jamais créés) ; réglage perdu au redémarrage.

- Port hôte 25565 occupé par un haproxy de l'utilisateur et :8080 par un autre service → ne jamais
  publier de port hôte par défaut ; `scripts/e2e-kind.sh` utilise un kubeconfig dédié `.tools/kubeconfig-ksmc`.
- Toujours `export KUBECONFIG=$PWD/.tools/kubeconfig-ksmc` ; supprimer le cluster kind après usage.
- Helm 4 : `--skip-crds` après `kubectl apply --server-side -f deploy/helm/ksmc/crds/` (sinon conflit SSA).
- `gh` 2.46 : pas de `--json` sur `gh pr checks` → `gh run list -b <branche>`.
- Ne pas utiliser `pkill -f <motif>` / `pgrep -f` dans une commande qui contient le motif : tue le shell de l'outil.
- Les tâches longues (e2e) doivent être lancées avec l'arrière-plan de l'outil, pas `&` (tuées sinon).
- Avant d'attendre un `exit=` dans `e2e.log`, SUPPRIMER le log : sinon on lit le résultat de l'exécution précédente.
- JetStream du chart : stockage fichier uniquement (pas de buckets KV en mémoire).
- jnats tire `bcprov-lts8on` : exclu dans controller (conflit fabric8 mock) et wrapper (inutile, mots de passe).
- BungeeCord 26.x refuse de démarrer sans serveur ni avec `priorities: []` (ajoute « lobby ») : serveur factice `ksmc-placeholder`.
- fabric8 `file().upload()` exige commons-compress et fermer le stdin d'un exec n'envoie pas EOF : l'e2e passe les petits fichiers en base64 dans la commande.
- Javalin : les filtres `before` ne s'appliquent pas aux upgrades WebSocket → authentifier dans `wsBeforeUpgrade`.
- E2E : `RestApiE2eTest` (@Order(1)) change le mot de passe admin initial en `e2e-admin-password` ; `ApiClient.admin()` gère les deux cas.
- Paper `latest` (26.x) et Velocity 4.x exigent Java 25 : l'e2e charge les images runtime java21 et java25.
- Tests des projets Java 8 : compilés en Java 17 → pas de `getFirst()`.
- fabric8 7.9.0 est aligné sur JOSDK 5.6.2 : ne pas monter fabric8 seul.
