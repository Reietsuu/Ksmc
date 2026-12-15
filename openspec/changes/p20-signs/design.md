# Design

## Context

Les copies d'un lobby viennent du même template et sont jetables : rien de ce qu'on y pose en jeu ne survit. L'état des services
est déjà dans la mémoire de chaque bridge (bucket `services`).

## Decisions

1. **Panneau = task du lobby + monde + position + task visée**, conservé par le module (volume du controller) et copié dans le bucket
   signé `signs`, comme les permissions. Le bloc panneau, lui, doit exister dans le template ; le bridge ne pose aucun bloc.
2. **Diffusion commune** : la logique « copier mes entrées, réessayer, réparer, ne vider que si le module est vraiment désactivé »
   passe du module `permissions` à l'API (`SignedMirror`) ; la vérification côté bridge devient `SignedEntries`.
3. **Création en jeu** : `/cloudsign create <task>` (permission `ksmc.command.sign`, opérateurs par défaut) envoie une requête au module
   sur le channel `ksmc-signs`. Un channel ne prouve pas l'émetteur : un serveur compromis pourrait ajouter ou retirer des panneaux,
   sans autre effet que d'envoyer les joueurs ailleurs. `config.ingame: false` ferme cette voie.
4. **Attribution locale et stable** : chaque serveur répartit les services entre ses panneaux, dans l'ordre de création ; un panneau
   garde son service tant qu'il est proposé. Sont écartés : le service courant, les services préparés et ceux dont l'état figure dans
   `hiddenStates` (défaut `INGAME`). Aucun service : texte « recherche ».
5. **Clic** : demande au proxy du joueur de l'envoyer (action `SEND` existante). Refusé sur le serveur si le service est plein ou en
   maintenance (sauf `ksmc.maintenance.bypass`) ; un clic par seconde.
6. **Textes** : `KsmcModule.spec.config.layouts`, quatre lignes par situation (`online`, `full`, `starting`, `maintenance`,
   `searching`), rechargés à chaud.
7. **Folia** : lecture et écriture du bloc sur le thread de sa région, par réflexion comme le reste du bridge.
8. **Bridge sur Folia** : il n'y était jamais chargé (`folia-supported` absent de `plugin.yml`), malgré la documentation. Corrigé ici,
   car les panneaux en dépendent : déclaration, actions joueurs sans l'ordonnanceur Bukkit, vérification sur un vrai serveur.

## Risks / Trade-offs

- Un chunk non chargé n'est pas mis à jour : il l'est dans la seconde qui suit son chargement.
- Un monde renommé dans le template rend ses panneaux inactifs ; ils restent listés et supprimables.
