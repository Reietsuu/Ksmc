## ADDED Requirements

### Requirement: Compatibilité Vault
Sur un serveur Bukkit où Vault est installé, le bridge SHALL fournir les groupes, préfixes, suffixes et permissions du réseau aux plugins qui
passent par Vault, en lecture seule. Sans groupe dans le réseau, il SHALL NOT se déclarer à Vault.

#### Scenario: Plugin de chat
- **WHEN** un plugin demande par Vault le préfixe d'un joueur
- **THEN** il reçoit celui de son groupe du réseau
