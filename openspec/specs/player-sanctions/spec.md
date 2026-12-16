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

### Requirement: Avertissements
Un avertissement SHALL être conservé dans l'historique avec un motif obligatoire, montré au joueur s'il est en ligne, et compté jusqu'à son
expiration ou son retrait. Quand le nombre d'avertissements en cours atteint un seuil configuré, la sanction prévue SHALL être appliquée.

#### Scenario: Seuil atteint
- **WHEN** un joueur reçoit son troisième avertissement et que ce seuil prévoit un mute d'une heure
- **THEN** il est mute une heure et l'historique montre l'avertissement et le mute

### Requirement: Signalements
Un joueur SHALL pouvoir signaler un autre joueur avec un motif. L'équipe en ligne SHALL en être prévenue sur tous les proxies, et le
signalement SHALL rester à traiter jusqu'à sa clôture. Les services SHALL ne pas recevoir l'identité de l'auteur.

#### Scenario: Équipe sur un autre proxy
- **WHEN** un joueur en signale un autre
- **THEN** les joueurs qui ont `ksmc.reports.notify` le voient, quel que soit leur proxy

#### Scenario: Signalements répétés
- **WHEN** un joueur signale deux fois de suite
- **THEN** le second signalement est refusé

### Requirement: Hiérarchie des modérateurs
En jeu, un modérateur SHALL NOT pouvoir poser ou lever la sanction d'un membre de l'équipe dont le groupe a une priorité égale ou supérieure à
la sienne, sauf si `hierarchy` est désactivé.

#### Scenario: Modérateur contre administrateur
- **WHEN** un modérateur tente de bannir un administrateur
- **THEN** la demande est refusée et aucune sanction n'est créée
