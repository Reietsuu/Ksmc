# Connexion unique (SSO)

## Why
Chaque membre de l'équipe a un mot de passe propre à Ksmc, à créer et à retirer à la main. Les réseaux qui ont déjà un fournisseur
d'identité (Keycloak, Authentik, Google...) veulent y gérer les accès.

## What Changes
- Connexion au dashboard par un fournisseur OpenID Connect, réglée dans le chart ; désactivée par défaut.
- Rôles donnés par les groupes du fournisseur, ou gérés dans Ksmc.

## Capabilities
### Modified Capabilities
- `access-control` : connexion unique.

## Impact
Controller (`auth`, `http`), chart (`auth.oidc`), dashboard (connexion, comptes), `docs/DASHBOARD.md`.
