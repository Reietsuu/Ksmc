## MODIFIED Requirements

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
