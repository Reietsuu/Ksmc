# Design

## Context

L'occupation des services est dans le bucket `services`, rafraîchie toutes les 5 s. Les proxies sont plusieurs : un ordre équitable demande
un arbitre commun. `serviceRequests` (p21) donne au module des demandes dont l'émetteur est garanti.

## Decisions

1. **File par task**, pas par service : le joueur veut une partie, et n'importe quel service ouvert de la task convient.
2. **Les proxies portent l'état, le module arbitre** : chaque proxy envoie toutes les 2 s la liste de ses joueurs en attente (depuis
   quand, prioritaires ou non) ; la réponse donne positions et départs. Un controller qui redémarre ou bascule reconstruit la file sans
   rien perdre ; un proxy muet 10 s voit ses joueurs retirés.
3. **Ordre** : prioritaires (`ksmc.queue.priority`) d'abord, puis ancienneté.
4. **Places** : `maxPlayers - onlinePlayers`, moins les départs accordés depuis moins de 10 s, car le compte des joueurs a jusqu'à 5 s de
   retard. Écartés : services préparés, en maintenance, ou dont l'état figure dans `closedStates` (défaut `INGAME`, `ENDING`).
5. **Interception** avant tout changement de serveur : mise en file si le service est plein, ou si sa task a déjà une file (sinon un
   nouveau venu prendrait la place libérée). Cet état est publié dans le bucket signé `queue` (`waiting.<task>`), écrit seulement quand
   une file apparaît ou disparaît. Jamais de file pour la connexion au réseau ni pour un service `fallback` : le joueur n'aurait nulle part
   où attendre. `ksmc.queue.bypass` passe outre.
6. **Sortie** : arrivée dans la task, déconnexion, `/queue leave`, départ vers un autre service non `fallback`, ou trois envois sans
   effet.
7. **Module muet** : après 10 s sans réponse, le proxy décide seul d'après le registre (place libre : envoi ; sinon attente).
8. **Commandes des modules** : `Platform.moduleCommands(noms, actif)` remplace la méthode propre aux sanctions.

## Risks / Trade-offs

- Une place peut être prise par un joueur qui a `ksmc.queue.bypass` : l'envoyé est alors refusé par le serveur et reste en file.
