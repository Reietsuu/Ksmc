# Design

1. **OpenID Connect, « authorization code » avec PKCE**, sans dépendance nouvelle : client HTTP du JDK et Jackson.
2. **Signature du jeton d'identité non vérifiée** : il vient directement du fournisseur en HTTPS, ce que la norme autorise (Core, 3.1.3.7).
   HTTPS est donc imposé ; émetteur, destinataire, expiration et `nonce` sont vérifiés.
3. **État dans un cookie signé** `HttpOnly`, `SameSite=Lax` : rien à partager entre les répliques du controller, et aucun jeton dans une
   adresse. Au retour, le dashboard échange ce cookie contre une session dans la minute.
4. **Compte lié à l'identifiant stable du fournisseur**, jamais au nom : un utilisateur qui s'y appelle `admin` n'obtient pas le compte `admin`.
5. **Session de 12 h** sans prolongation (7 jours renouvelables avec un mot de passe) : un compte fermé ou changé de groupe chez le fournisseur
   l'est dans Ksmc au plus tard 12 h après. Les jetons d'API restent valables jusqu'à sa prochaine connexion ou la suppression du compte.
6. **La connexion par mot de passe reste possible** : accès de secours si le fournisseur est en panne.
7. **CLI** : jeton d'API créé dans le dashboard, sans parcours de navigateur dans le terminal.
