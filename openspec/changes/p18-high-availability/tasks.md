# Tasks

## 1. Controller et messagerie

- [x] 1.1 `leader/Leadership` (Lease, label, perte = arrêt) et `leader/StandbyServer` ; tests ; vérifier `./gradlew :ksmc-controller:test -q`
- [x] 1.2 `KsmcController` : rien ne démarre avant l'élection, verrou rendu en dernier ; même vérification
- [x] 1.3 Réplicas des streams et buckets (`KSMC_NATS_REPLICAS`) ; tests ; vérifier `./gradlew :ksmc-messaging-nats:test -q`
- [x] 1.4 Commit + push (`feat(controller): leader election with hot standby`)

## 2. Chart et bascule réelle

- [x] 2.1 Chart : Service sur l'actif, stratégie, PDB, répartition, volume, notes, `values-ha.yaml` ; vérifier `helm lint` et `helm template`
- [ ] 2.2 `scripts/e2e-ha.sh` (2 controllers + 3 NATS : perte de l'actif, d'un NATS) appelé par `e2e-kind.sh` ; vérifier en local puis en CI
- [x] 2.3 Docs : haute disponibilité (installation, migration, limites), ROADMAP, MODULES/TESTING ; vérifier `openspec validate --all --strict`
- [x] 2.4 Commit + push (`feat(chart): high availability`)

## Workflow follow-up

- Merger `feat/p18-high-availability` une fois la CI verte, puis `openspec archive p18-high-availability`.
