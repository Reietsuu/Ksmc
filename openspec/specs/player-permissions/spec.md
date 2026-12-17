# player-permissions Specification

## Purpose
Gérer les groupes et permissions des joueurs en un seul endroit et les appliquer sur tous les proxies et serveurs du réseau.

## Requirements

### Requirement: Groupes et joueurs
Le module `permissions` SHALL gérer des groupes (priorité, préfixe, suffixe, héritage, groupe par défaut, permissions) et des
joueurs (groupes, permissions propres). Une permission SHALL pouvoir être accordée ou refusée, limitée dans le temps et limitée
à une task ; l'appartenance à un groupe SHALL pouvoir être limitée dans le temps.

#### Scenario: Grade temporaire
- **WHEN** un joueur reçoit le groupe `vip` pour 30 jours
- **THEN** il en a les permissions, et les perd à l'échéance sans intervention

#### Scenario: Héritage en boucle
- **WHEN** on fait hériter `a` de `b` alors que `b` hérite de `a`
- **THEN** la modification est refusée avec une explication

### Requirement: Résolution prévisible
Les permissions propres au joueur SHALL l'emporter sur celles de ses groupes, et un groupe de priorité supérieure sur un groupe
de priorité inférieure. Dans une même source, la permission la plus précise SHALL l'emporter, puis celle limitée à la task, puis
le refus. Sans réponse, la plateforme SHALL garder son comportement.

#### Scenario: Joker et refus
- **WHEN** un groupe accorde `essentials.*` et refuse `essentials.ban`
- **THEN** ses membres ont `essentials.kick` mais pas `essentials.ban`

### Requirement: Effet immédiat sur le réseau
Une modification SHALL s'appliquer aux joueurs connectés sans reconnexion ni redémarrage, sur Velocity, BungeeCord, Bukkit,
Fabric et NeoForge.
Les permissions déjà reçues SHALL rester appliquées si le controller ou NATS devient indisponible.

#### Scenario: Retrait d'un droit
- **WHEN** un administrateur retire un groupe à un joueur connecté
- **THEN** le proxy et son serveur refusent les permissions de ce groupe en quelques secondes

#### Scenario: Redémarrage du controller
- **WHEN** le controller redémarre ou bascule
- **THEN** aucun joueur ne perd de permission

### Requirement: Administration contrôlée
La lecture SHALL exiger `permissions.read` et l'écriture `permissions.write`, par l'API REST, la CLI et le dashboard. Un service
SHALL NOT pouvoir modifier les permissions.

#### Scenario: Compte en lecture seule
- **WHEN** un compte sans `permissions.write` tente d'accorder un groupe
- **THEN** la requête est refusée avec 403

### Requirement: Module désactivable
Sans le module, les serveurs SHALL garder leur comportement habituel. Supprimer ou désactiver le module SHALL cesser d'appliquer
ses permissions, en conservant les données pour une réactivation.

#### Scenario: Désactivation puis réactivation
- **WHEN** le module est désactivé puis réactivé
- **THEN** les groupes et joueurs enregistrés sont retrouvés

### Requirement: Serveurs moddés
Sur Fabric et NeoForge, les permissions du réseau SHALL répondre aux API de permissions que les mods utilisent. Sans réponse du réseau,
le mod SHALL garder sa réponse par défaut. Sur NeoForge, un autre gestionnaire de permissions configuré SHALL être respecté.

#### Scenario: Permission d'un mod
- **WHEN** un groupe accorde `monmod.*` et qu'un mod vérifie `monmod.home` pour un de ses membres
- **THEN** le mod reçoit une réponse positive, sans que le joueur soit opérateur

### Requirement: Commandes de base sur serveur moddé
Sur Fabric et NeoForge, `minecraft.command.<nom>` SHALL accorder ou refuser une commande réservée aux opérateurs, et refuser une commande
ouverte à tous. Les droits vérifiés SHALL être ceux du joueur qui a tapé la commande.

#### Scenario: Modérateur non opérateur
- **WHEN** un joueur non opérateur a la permission `minecraft.command.kick`
- **THEN** il peut utiliser `/kick`, mais pas `/ban`

#### Scenario: Commande exécutée au nom d'un autre
- **WHEN** un joueur qui n'a que `minecraft.command.execute` tape `/execute as Admin run op Joueur`
- **THEN** la commande `op` lui est refusée, même si Admin en a le droit

#### Scenario: Rechargement
- **WHEN** un administrateur tape `/reload`
- **THEN** les permissions des commandes restent appliquées

### Requirement: Import LuckPerms
Le module SHALL importer les groupes et joueurs d'un fichier d'export LuckPerms en les fusionnant avec l'existant, après un compte rendu
consultable sans rien écrire. Ce qui n'a pas d'équivalent SHALL être ignoré et signalé, jamais élargi. Un fichier illisible SHALL NOT
modifier les données.

#### Scenario: Droit limité à un monde
- **WHEN** l'export contient une permission limitée au monde `nether`
- **THEN** elle n'est pas importée et le compte rendu la cite

#### Scenario: Aperçu
- **WHEN** un administrateur demande un aperçu
- **THEN** il voit le nombre de groupes, joueurs et permissions, et ce qui serait ignoré, sans aucune modification

### Requirement: Compatibilité Vault
Sur un serveur Bukkit où Vault est installé, le bridge SHALL fournir les groupes, préfixes, suffixes et permissions du réseau aux plugins qui
passent par Vault, en lecture seule. Sans groupe dans le réseau, il SHALL NOT se déclarer à Vault.

#### Scenario: Plugin de chat
- **WHEN** un plugin demande par Vault le préfixe d'un joueur
- **THEN** il reçoit celui de son groupe du réseau

### Requirement: Import CloudPerms
Le module SHALL importer les groupes du fichier `permissions.json` de CloudNet et les joueurs d'un export JSON de sa base, en les fusionnant
avec l'existant, après un compte rendu facultatif qui n'écrit rien. Ce qui n'a pas d'équivalent SHALL être ignoré et cité. Les mots de passe
présents dans le fichier SHALL NOT être enregistrés.

#### Scenario: Groupe avec une interdiction
- **WHEN** un groupe CloudNet a une permission de `potency` négative
- **THEN** elle est importée comme une interdiction et le compte rendu signale la différence de règle

#### Scenario: Joueurs avant les groupes
- **WHEN** un joueur appartient à un groupe qui n'existe pas encore
- **THEN** l'appartenance est ignorée et le compte rendu demande d'importer d'abord `permissions.json`
