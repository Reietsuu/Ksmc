# Tasks

## 1. Identité par service

- [x] 1.1 `ServicePermissions`, connexion par jeton et `PersistentConnection` ; vérifier `./gradlew :ksmc-messaging-nats:test -q`
- [x] 1.2 `NKey`, `NatsAuthCallout`, Secret `ksmc-nats-callout` ; tests contre NATS 2.15.1 ; vérifier `./gradlew :ksmc-controller:test --tests '*NatsAuthCallout*' -q`
- [x] 1.3 Wrapper, bridges et `PodFactory` : jeton du Pod au lieu du mot de passe ; chart `auth_callout` ; vérifier `helm lint deploy/helm/ksmc`

## 2. Messages relayés et contenu falsifié

- [x] 2.1 `Origin` : filtrage des commandes, rapports, annonces et actions joueurs ; tests (consommateur, lecture directe, réponse)
- [x] 2.2 `BridgeHub` : le sujet fait foi ; sujet `pev.<proxy>.<type>`, ancienne forme acceptée

## 3. Vérification

- [x] 3.1 Docs MESSAGING (droits, mise à jour, limites) et ROADMAP
- [ ] 3.2 E2E : jeton d'un vrai Pod limité à ses sujets, montée de version ; vérifier en CI (`gh run watch`)
