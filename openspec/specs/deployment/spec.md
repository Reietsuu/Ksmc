# deployment Specification

## Purpose
Permettre d'installer, configurer, mettre à jour et retirer Ksmc sur n'importe quel cluster
Kubernetes conforme, avec un seul chart Helm.

## Requirements

### Requirement: Installation par Helm
Ksmc SHALL s'installer avec `helm install ksmc deploy/helm/ksmc -n <namespace>` et installer les CRDs,
le RBAC minimal, le controller et un serveur NATS.

#### Scenario: Installation sur cluster vide
- **WHEN** l'opérateur installe le chart sur un cluster kind vide
- **THEN** en moins de 3 minutes le Pod du controller et le Pod NATS sont `Ready`

### Requirement: Santé du controller
Le controller SHALL exposer `/healthz` (process vivant) et `/readyz` (connecté à l'API Kubernetes et à NATS).

#### Scenario: Readiness
- **WHEN** NATS est indisponible
- **THEN** `/readyz` répond 503 et `/healthz` répond 200

### Requirement: Configuration par values
Le chart SHALL permettre de configurer : images et tags, ressources du controller, classe de stockage
et taille du template store, activation de NATS embarqué ou URL NATS externe, type de Service des proxies,
et l'installation des définitions de logiciels par défaut.

#### Scenario: NATS externe
- **WHEN** l'opérateur installe avec `nats.enabled=false` et `nats.url=nats://ext:4222`
- **THEN** aucun Pod NATS n'est créé et le controller se connecte à l'URL fournie

### Requirement: Désinstallation sûre
La désinstallation SHALL supprimer controller et NATS sans supprimer les CRDs ni les volumes des services statiques.

#### Scenario: helm uninstall
- **WHEN** l'opérateur exécute `helm uninstall ksmc`
- **THEN** les CRDs et les PersistentVolumeClaims des services statiques existent toujours

### Requirement: Réglages de haute disponibilité du chart
Le chart SHALL permettre de choisir le nombre de réplicas du controller, le mode d'accès de son volume et un volume existant.
Avec plusieurs réplicas, il SHALL créer un PodDisruptionBudget, préférer des nœuds différents et mettre à jour les Pods un par un.

#### Scenario: Volume non partagé
- **WHEN** plusieurs réplicas sont demandés avec un volume `ReadWriteOnce` géré par le chart
- **THEN** les notes d'installation avertissent que la panne d'un nœud n'est pas couverte

### Requirement: Mise à jour directe depuis une ancienne version
Le chart SHALL pouvoir être mis à jour directement vers la version courante depuis chaque version mineure prise en charge, listée dans la
documentation. Les comptes, les volumes, les services statiques et leurs fichiers, et les données du controller SHALL être conservés.

#### Scenario: Cluster resté sur une ancienne version
- **WHEN** un administrateur met à jour les CRDs puis le chart depuis une version prise en charge, sans passer par les versions intermédiaires
- **THEN** le controller démarre, le service statique retrouve ses fichiers et les comptes gardent leur mot de passe

#### Scenario: Préparation d'une version
- **WHEN** une PR change la version du chart
- **THEN** la mise à jour est essayée depuis chaque version mineure prise en charge
