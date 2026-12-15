## ADDED Requirements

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
