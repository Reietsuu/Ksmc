# player-sanctions Specification

## Purpose
Bannir un joueur ou l'empêcher d'écrire sur tout le réseau, et garder l'historique des sanctions.

## Requirements

### Requirement: Bannissement du réseau
Un joueur banni SHALL être refusé par tous les proxies avec le motif et la fin de la sanction, et SHALL être expulsé s'il est en ligne.
Le bannissement SHALL cesser à son terme ou à sa levée, même si le controller est arrêté à l'échéance.

#### Scenario: Joueur en ligne
- **WHEN** un joueur connecté est banni
- **THEN** il est expulsé avec le motif et ne peut plus se reconnecter, quel que soit le proxy

#### Scenario: Fin de la sanction
- **WHEN** la durée d'un bannissement est écoulée
- **THEN** le joueur peut se reconnecter

### Requirement: Mute du réseau
Le chat et les commandes de message d'un joueur mute SHALL être bloqués sur les serveurs du réseau, sans le déconnecter.

#### Scenario: Message d'un joueur mute
- **WHEN** un joueur mute écrit dans le chat
- **THEN** personne ne reçoit le message et le joueur voit le motif et la fin du mute

### Requirement: Historique
Chaque sanction SHALL être conservée avec son motif, son auteur et sa date, y compris après sa levée ou son expiration. Les services
SHALL ne recevoir que les sanctions actives, sans leur auteur.

#### Scenario: Levée
- **WHEN** un bannissement est levé
- **THEN** le joueur peut entrer et l'historique montre le bannissement, qui l'a levé et quand

### Requirement: Gestion des sanctions
Les sanctions SHALL être gérables par l'API REST, la CLI, le dashboard et les commandes des proxies. Chaque voie SHALL vérifier une
permission, et seul un proxy SHALL pouvoir transmettre une demande venue du jeu.

#### Scenario: Demande d'un serveur de jeu
- **WHEN** un serveur de jeu envoie une demande de bannissement au module
- **THEN** elle est refusée et aucune sanction n'est créée

#### Scenario: Module désactivé
- **WHEN** le module n'est pas actif
- **THEN** les proxies n'enregistrent aucune commande de sanction
