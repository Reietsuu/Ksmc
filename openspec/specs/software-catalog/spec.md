# software-catalog Specification

## Purpose
Décrire de façon déclarative les logiciels Minecraft (serveurs et proxies) et savoir obtenir
l'artefact exact à exécuter pour un couple logiciel + version.

## Requirements

### Requirement: Définition déclarative d'un logiciel
Une `SoftwareDefinition` SHALL indiquer : nom, environnement (`proxy` | `server`), type de résolveur,
paramètres du résolveur, versions Java compatibles par plage de versions Minecraft, et arguments de lancement.

#### Scenario: Logiciel personnalisé par URL
- **WHEN** l'utilisateur crée une `SoftwareDefinition` `mypaper` de résolveur `url` avec un modèle d'URL contenant `{version}`
- **THEN** un service utilisant `mypaper` version `1.21.4` télécharge l'URL avec `{version}` remplacé par `1.21.4`

### Requirement: Logiciels par défaut
L'installation SHALL fournir les définitions `paper`, `folia`, `purpur`, `pufferfish`, `spigot`, `velocity`, `bungeecord`, `waterfall`,
`fabric`, `forge`, `neoforge` et `sponge`, désactivables par une valeur du chart. Elle SHALL conserver une définition du même nom créée par l'utilisateur.

#### Scenario: Catalogue initial
- **WHEN** Ksmc vient d'être installé avec les valeurs par défaut
- **THEN** `kubectl get mcsw` liste les douze définitions

#### Scenario: Définition existante
- **WHEN** l'utilisateur avait créé sa propre définition `purpur` avant la mise à jour
- **THEN** elle n'est pas modifiée et la mise à jour aboutit

#### Scenario: Serveur Sponge derrière Velocity
- **WHEN** un serveur `sponge` démarre dans un namespace qui a un proxy Velocity
- **THEN** sa config Sponge active le forwarding `MODERN` avec le secret partagé

### Requirement: Résolution de version
Le système SHALL accepter une version exacte, `latest` (dernière version stable) ou un numéro de build explicite,
et SHALL publier dans `status` de la définition les versions disponibles connues.

#### Scenario: Version latest
- **WHEN** une task demande `paper` en version `latest`
- **THEN** le service démarre avec la dernière version stable de Paper et la version effective est inscrite dans le `status` du service

#### Scenario: Version inexistante
- **WHEN** un service demande `paper` version `0.0.1`
- **THEN** le service passe en phase `Failed` avec la raison `SoftwareResolutionFailed`

### Requirement: Intégrité et cache des artefacts
Les artefacts téléchargés SHALL être vérifiés par checksum quand la source en fournit un, et SHALL être mis
en cache partagé pour qu'une même version ne soit téléchargée ou construite qu'une fois par cluster.

#### Scenario: Deuxième service
- **WHEN** un deuxième service démarre avec le même logiciel et la même version
- **THEN** il utilise l'artefact du cache sans nouveau téléchargement

### Requirement: Logiciels à construire
Pour Spigot/Bukkit, le système SHALL construire l'artefact via BuildTools une seule fois par version et le
stocker dans le cache ; les services en attente SHALL rester en phase `Preparing` pendant la construction.
Une construction en échec SHALL être relancée automatiquement, d'abord après 5 minutes, puis de moins en moins souvent.

#### Scenario: Premier service Spigot
- **WHEN** le premier service `spigot` `1.20.4` est créé
- **THEN** une construction est lancée, le service est `Preparing`, puis `Running` après la fin de la construction

#### Scenario: Site de téléchargement indisponible
- **WHEN** une construction échoue puis que le site redevient disponible
- **THEN** une nouvelle construction est lancée sans intervention et le service démarre

### Requirement: Choix automatique de Java
Le système SHALL choisir l'image runtime Java compatible : version minimale annoncée par la source si elle en
fournit une, sinon règles par version Minecraft (8 jusqu'à 1.16.5, 17 de 1.17 à 1.20.4, 21 de 1.20.5 à 1.21.x,
25 à partir de 26.1), sauf si la task impose une image.

#### Scenario: Serveur legacy
- **WHEN** un service `paper` `1.8.8` est créé
- **THEN** son Pod utilise l'image `ksmc-runtime:java8`

#### Scenario: Version à numérotation annuelle
- **WHEN** un service `paper` `26.1.2` est créé
- **THEN** son Pod utilise l'image `ksmc-runtime:java25`

### Requirement: Logiciel envoyé par l'utilisateur
Une `SoftwareDefinition` de résolveur `upload` SHALL utiliser les JAR envoyés au controller pour elle, une version par envoi.
Une version non envoyée SHALL faire échouer le service avec la raison `SoftwareResolutionFailed`.

#### Scenario: Spigot compilé localement
- **WHEN** l'utilisateur envoie `spigot-1.21.4.jar` comme version `1.21.4` de la définition `mon-spigot` de résolveur `upload`
- **THEN** un service `mon-spigot` `1.21.4` démarre avec ce JAR sans téléchargement externe

#### Scenario: Version absente
- **WHEN** un service demande `mon-spigot` version `1.20.1` qui n'a pas été envoyée
- **THEN** le service passe en phase `Failed` avec la raison `SoftwareResolutionFailed`

### Requirement: Fork construit depuis git
Une `SoftwareDefinition` de résolveur `git` SHALL construire le JAR dans un Job à partir d'un dépôt et d'une ref dérivée de la
version, une seule fois par ref, avec des identifiants lus dans un Secret quand le dépôt est privé. Une construction SHALL
pouvoir être relancée à la demande.

#### Scenario: Fork de Paper
- **WHEN** un service utilise la définition `mon-fork` (résolveur `git`, `ref: ver/{version}`) en version `1.21.4`
- **THEN** un Job clone la ref `ver/1.21.4`, lance la commande de construction, le service est `Preparing` puis `Running` avec le JAR produit

#### Scenario: Branche mise à jour
- **WHEN** l'utilisateur lance `ksmc software rebuild mon-fork 1.21.4`
- **THEN** l'artefact est supprimé et le prochain service démarré déclenche une nouvelle construction
