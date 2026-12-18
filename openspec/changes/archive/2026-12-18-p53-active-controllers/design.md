# Design

## Decisions

1. **Workers séparés du coordinateur** plutôt qu'une bascule de rôle à chaud : le controller actif garde tout ce qui ne doit tourner
   qu'une fois (modules, planification, API, callout NATS) et rien ne change pour lui ; les workers démarrent un sous-ensemble.
2. **Hachage de rendez-vous** sur les Leases des membres, calculé par chacun : pas de coordination, et un membre qui part ne
   déplace que sa part. Clé = type/nom ; une task et ses services peuvent être chez deux membres (ils ne passent que par l'API).
3. **Période d'observation (10 s)** d'un nouveau membre et **expiration (15 s)** : les vues des membres concordent avant tout
   transfert ; un membre qui ne renouvelle plus son Lease s'arrête (comme le verrou du coordinateur). Il reste une fenêtre de
   quelques centaines de millisecondes (décalage des informers) où deux membres peuvent traiter la même ressource : les écritures
   sont idempotentes (noms fixes, server-side apply).
4. **Non-propriétaire** : `noUpdate` + revérification à 5 s, sans filtre d'événements, pour reprendre une part sans redémarrage.
5. **Extensions de modules** : les workers ne chargent pas les modules ; si une extension agit sur les services, le coordinateur
   annonce `ksmc.io/exclusive` sur son Lease et prend tout.
6. **Stockage** : les workers lisent les artefacts au même endroit (volume `ReadWriteMany` ou S3) ; avertissement du chart sinon.
