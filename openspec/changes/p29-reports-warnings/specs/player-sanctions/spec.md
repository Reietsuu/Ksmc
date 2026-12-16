## ADDED Requirements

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
