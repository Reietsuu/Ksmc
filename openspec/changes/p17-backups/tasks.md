# Tasks

## 1. Modèle et wrapper

- [x] 1.1 `ksmc-api` : `ServiceTaskSpec.backup` + règle de validation, annotation, CRDs ; `ksmc-wire` : `ServiceManifest.restore`, `BackupRequest` ; vérifier `./gradlew :ksmc-api:test :ksmc-wire:test checkCrds -q`
- [x] 1.2 `ksmc-wrapper` : commande `ksmc:backup` (save-off/flush/save-on, flux, coupure sur erreur) ; tests ; vérifier `./gradlew :ksmc-wrapper:test -q`
- [x] 1.3 `ksmc-wrapper` : restauration à la préparation (marqueur, exclusions, archive invalide) ; tests ; vérifier `./gradlew :ksmc-wrapper:test -q`
- [x] 1.4 Commit + push (`feat(wrapper): hot backups and restore`)

## 2. Controller

- [x] 2.1 `backup/BackupManager` (demande, réception, rétention, restauration) + routes internes + manifest ; tests ; vérifier `./gradlew :ksmc-controller:test -q`
- [x] 2.2 `backup/BackupScheduler` (cron, rattrapage, limite de 2) ; tests ; même vérification
- [x] 2.3 `http/BackupApi`, permission, OpenAPI, audit, métrique ; tests ; même vérification
- [x] 2.4 Commit + push (`feat(controller): scheduled backups of static services`)

## 3. Outils et documentation

- [ ] 3.1 CLI `ksmc service backup` ; tests ; vérifier `./gradlew :ksmc-cli:test -q`
- [ ] 3.2 Dashboard : bloc « Sauvegardes » ; test vitest ; vérifier `cd dashboard && npm test`
- [ ] 3.3 E2E : sauvegarder, modifier, restaurer un service statique ; vérifier en CI (`gh run watch`)
- [ ] 3.4 Docs : USAGE, ROADMAP, OBSERVABILITY, taille du PVC ; vérifier `openspec validate --all --strict`
- [ ] 3.5 Commit + push (`feat: backups in CLI and dashboard`)

## Workflow follow-up

- Merger `feat/p17-backups` une fois la CI verte, puis `openspec archive p17-backups`.
