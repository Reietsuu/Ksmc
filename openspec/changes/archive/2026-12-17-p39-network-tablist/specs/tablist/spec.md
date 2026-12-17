## ADDED Requirements

### Requirement: Joueurs des autres serveurs
Quand `otherServersFormat` est réglé, le module `tablist` SHALL ajouter sur Velocity les joueurs des autres serveurs du réseau, quel que soit
leur proxy, dans la limite de 80 lignes et en commençant par les groupes de plus haute priorité. Un joueur qui a la permission
`ksmc.tablist.hidden`, donnée telle quelle, SHALL NOT être ajouté. Sans ce réglage, la liste SHALL rester celle du serveur.

#### Scenario: Joueur d'un autre proxy
- **WHEN** Alice et Bob sont sur deux serveurs et deux proxies différents
- **THEN** Alice voit Bob et son serveur dans la liste

#### Scenario: Les joueurs se rejoignent
- **WHEN** Bob rejoint le serveur d'Alice
- **THEN** la ligne ajoutée est retirée, et celle du serveur reste

#### Scenario: Joueur caché
- **WHEN** Bob a la permission `ksmc.tablist.hidden`
- **THEN** il n'apparaît pas dans la liste des autres serveurs
