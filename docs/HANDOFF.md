# Handoff (état de reprise)

Dernière mise à jour : 2026-12-16 (v0.8.0)

- **p25** (branche `feat/p25-offsite-backups`) : sauvegardes copiées vers S3 (`MirroredStorage`, `S3ArtifactStorage`, `backups.offsite`).
- **p26** (branche `feat/p26-network-backups`, au-dessus de p25) : sauvegarde du réseau (`NetworkBackups`) ; restauration appliquée au
  démarrage du controller (`restore-ready/` sur le volume).
- **p27** (branche `feat/p27-tablist`, au-dessus de p26) : module `tablist`, affiché par les proxies (`NetworkTablist`).
- **p28** (branche `feat/p28-queue-groups`, au-dessus de p27) : `waitingTask` (file à l'entrée) et module `party`.
- **p29** (branche `feat/p29-reports-warnings`, au-dessus de p28) : `/report`, `/warn` et hiérarchie dans le module `sanctions`.
- **p30** (branche `feat/p30-npc-vault`, au-dessus de p29) : PNJ (`BukkitNpcs`) et Vault (`VaultBridge`).
- **p31** (branche `feat/p31-software-bedrock`, au-dessus de p30) : Purpur, Pufferfish, `expose.bedrock` (`GeyserPlugins`).
- **p32** (branche `feat/p32-sso`, au-dessus de p31) : connexion unique OpenID Connect (`OidcClient`, `OidcApi`).
- **p33** (branche `feat/p33-english`, au-dessus de p32) : dashboard et CLI en anglais (`i18n/`, `Lang`).
- **p34** (branche `feat/p34-load-tests`, au-dessus de p33) : essai de charge (`scripts/load-kind.sh`) et corrections (`NetworkPlayers`, `BridgeHub.enqueue`).
- **CI** (branche `fix/ci-downloads`) : cache GitHub limité à 10 Go ; plein, il perd les dépendances et Maven Central répond 429. Seuls `build` et
  `e2e` y écrivent leur copie. Une branche `feat/` ou `fix/` n'a de CI qu'avec une PR ouverte.
- **v0.8.0** publiée (2026-12-16) : p25 à p34 (PR #46 à #56), tous archivés. Restent les essais du propriétaire avec un vrai client (Java, Bedrock).
- **v0.7.1** (2026-12-15) : corrige la v0.7.0, qui fait planter NeoForge 26.1 et 26.2 au démarrage (classe de configuration renommée en 26.3).
- **p24** (PR #44) : `scripts/e2e-kind.sh` essaie les bridges Fabric et NeoForge dans de vrais serveurs (`:ksmc-e2e:moddedTest`). La CI peut
  donc devenir rouge à la sortie d'une version de Minecraft.
- **v0.7.0** (2026-12-15) : permissions sur Fabric et NeoForge, import LuckPerms (p23, PR #42).
- **À faire** : essayer l'import avec un vrai fichier `/lp export`, puis retirer la mention « expérimental » de `docs/PERMISSIONS.md`.
- **Piège** : Minecraft 26.4 a refondu les commandes (`Commands.getDispatcher()` supprimé) ; un bridge compilé contre 26.3 doit attraper
  aussi `LinkageError`. NeoForge 26.4 (bêta) : `CommandEvent.getParseResults()` a changé de type, la v0.6.1 y casse toutes les commandes.
- **v0.6.1** (2026-12-15) : première version complète avec les sanctions (p21, PR #37), la file d'attente (p22, PR #38) et la relance des
  constructions ratées (PR #39).
- **v0.6.0 incomplète** : tag et images seulement. GitHub Packages a répondu 409 pendant l'envoi Maven et refuse de remplacer un fichier.
  Depuis, `publishToGitHubPackages` (build-logic) reprend un envoi coupé : `gh run rerun <id> --failed` suffit.
- **CI** : les échecs « 429 Too Many Requests » viennent de Maven Central ; relancer avec `gh run rerun <id> --failed`.
- **v0.5.0 publiée** (2026-12-15) : permissions (p19), panneaux et bridge sur Folia (p20).
- **À tester par le propriétaire avec un client récent** : clic sur un panneau, permissions et mute sur Paper.
- **Pièges** : interdire l'écriture d'un bucket NATS ne suffit pas (relais JetStream), d'où `SignedValue` ; un channel ne prouve pas son
  émetteur, d'où `ModuleContext.serviceRequests`.

- **Mergés dans `main` depuis la v0.2.0** : #27 (BungeeCord depuis GitHub Releases), #26 (`service.deleted`, 404),
  #28 (p16 permissions NATS, archivé).
- **v0.3.0 publiée** (2026-12-14) : PR #30 (versions chart/docs/exemples) puis tag `v0.3.0` sur `main`.
  La v0.2.0 ne s'installe plus avec `helm install --wait` (Jenkins de BungeeCord fermé).
- **Reste** : transfert de joueurs 1.20.5+ à tester par le propriétaire avec un vrai client.

- **p13-multiproxy terminé** (PR #17) : session unique (UUID + pseudo sans casse), commandes réseau, transfert à
  l'arrêt via `ProxyPreShutdownEvent`, tasks proxy multiples. Transfer 1.20.5+ testé en unitaire seulement.
- **p14-proxy-watchdog terminé et archivé** (PR #18, #21) ; p13 archivé (PR #20).
- **p15-plugin-metrics terminé** (PR #19) et archivé (`chore/archive-p15`) : API de métriques des plugins 1.1.0,
  rendu wrapper, statut heap/GC, dashboard.
- **PR #22 mergée** : `ActionApi.edit()` réessaie sur 409 (conflit avec une écriture du reconciler).
- **PR #24 mergée** : test e2e `/glist` multi-proxy fiabilisé (sessions réécrites + nouvel essai).
- **v0.2.0** (2026-12-11) : PR `chore/release-v0.2.0` (versions chart/docs/exemples) puis tag `v0.2.0` sur `main`.
- OpenSpec reste en 1.14.1 (2.3.0 disponible, montée à faire plus tard sur une branche dédiée, décision du propriétaire).

- **Mergé dans `main`** : p01 → p09 (PR #1 à #9), CI verte, changes archivés.
- **v0.1.0 publiée** (2026-10-20) : p01 → p12 mergés (PR #1 à #12), tous les changes archivés. Release GitHub
  (chart, CRDs, CLI, bridges, exemples, SHA256SUMS), images ghcr `0.1.0` (controller, cli, runtime java8/17/21/25
  + variantes `-jdk`), artefacts Maven `0.1.0` (GitHub Packages).
- Reste ouvert : p12 1.3 (e2e complet en local) non exécuté, décision du propriétaire. Suite : docs/ROADMAP.md.
- Dashboard : `./gradlew build` exécute `npm ci`/`npm run build`/`npm test` (sous-projet `:dashboard`, npm du système).
  Essai navigateur local possible sans cluster : `vite preview` + Playwright avec `page.route`/`page.routeWebSocket`.
- **`service.deleted`** : publié pour toute suppression par un informer dédié (`ServiceDeletionWatcher`), sans
  finalizer ; seules les suppressions faites pendant que le controller est arrêté ne sont pas publiées.
- **Permissions NATS (p16)** : identité par service via Auth Callout (docs/MESSAGING.md, section Sécurité). Reste possible :
  faux événement cloud ou fausse entrée `services` par relais JetStream (piste : comptes NATS séparés, ROADMAP).
- **Corrigé** : `scripts/e2e-upgrade.sh` échouait parfois (« métriques absentes après mise à jour », 2026-10-22)
  sans lien avec le change ; la vérification lit `/metrics` 20 s après le redémarrage du controller.
- E2E Velocity : le limiteur de connexions (3 s par IP) refuse deux connexions rapprochées via port-forward.
- CI : chaque push d'une branche feat/ lance la CI deux fois
  (push + pull_request) — changement du workflow refusé par les permissions, à faire par l'utilisateur.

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
- CI : trop de branches poussées en même temps → Maven Central répond 429 ; relancer (`gh run rerun <id> --failed`).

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
