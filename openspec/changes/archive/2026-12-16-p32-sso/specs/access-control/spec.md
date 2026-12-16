## ADDED Requirements

### Requirement: Connexion unique
Le dashboard SHALL pouvoir connecter un utilisateur par un fournisseur OpenID Connect réglé dans le chart. Ses groupes SHALL pouvoir lui donner
des rôles à chaque connexion ; sans rôle, la connexion SHALL être refusée. La connexion par mot de passe SHALL rester disponible.

#### Scenario: Membre de l'équipe
- **WHEN** un utilisateur du groupe relié au rôle `operator` se connecte par le fournisseur
- **THEN** il a une session avec les droits de ce rôle, sans mot de passe Ksmc

#### Scenario: Changement de groupe
- **WHEN** il se reconnecte après avoir quitté tous les groupes reliés à un rôle
- **THEN** la connexion est refusée et ses jetons d'API n'ont plus de droits

### Requirement: Séparation des comptes
Un compte de connexion unique SHALL être lié à l'identifiant stable du fournisseur. Un nom déjà utilisé par un autre compte SHALL NOT donner
accès à ce compte.

#### Scenario: Nom déjà pris
- **WHEN** un utilisateur nommé `admin` chez le fournisseur se connecte alors qu'un compte local `admin` existe
- **THEN** la connexion est refusée et le compte local est inchangé
