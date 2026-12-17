## ADDED Requirements

### Requirement: Registre des joueurs signé
Chaque proxy SHALL signer les entrées du bucket `players` qu'il écrit et leurs suppressions, avec une clé que le controller publie dans le
registre des services. Les proxies, les modules, l'API et les plugins SHALL ignorer une entrée non signée, altérée, recopiée sous un autre
joueur, signée par un autre proxy que celui qu'elle nomme, ou rejouée. Les proxies démarrés avant la mise à jour SHALL continuer de lire et
d'écrire le registre.

#### Scenario: Joueur inventé
- **WHEN** un serveur fait écrire par JetStream une entrée qui place Steve sur `proxy-1`
- **THEN** Steve n'apparaît pas en ligne et peut se connecter

#### Scenario: Fausse déconnexion
- **WHEN** un serveur fait écrire par JetStream une suppression pour un joueur en ligne
- **THEN** les proxies le voient toujours en ligne

#### Scenario: Panne du controller
- **WHEN** le controller est arrêté assez longtemps pour que le registre des services expire
- **THEN** les proxies continuent de reconnaître les joueurs des autres proxies
