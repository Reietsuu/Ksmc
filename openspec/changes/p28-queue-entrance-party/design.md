# Design

1. **Salle d'attente = une task ordinaire** choisie par l'administrateur : un client Minecraft ne peut pas rester connecté sans serveur, et un
   petit monde vide suffit. Sans `waitingTask`, rien ne change.
2. **Un lobby qui a de la place est toujours préféré**, même de priorité plus basse, à la salle d'attente.
3. **Module `party` séparé de `queue`** : les groupes servent aussi sans file d'attente.
4. **Le chef entraîne le groupe** : son proxy envoie les membres après son arrivée. Pas de retour forcé au lobby (`followToLobby: false`).
5. **Places groupées** : le chef demande autant de places que son groupe a de membres. Le service le plus vide lui est gardé ; les joueurs
   seuls passent sur les autres. Un groupe plus grand que le service est envoyé quand même dès qu'il le peut.
6. **Groupes enregistrés** dans les données du module : ils survivent au remplacement du controller. Un membre hors ligne 2 minutes en sort.

## Limites
- Les places d'un groupe sont réservées 10 s, le temps que les membres arrivent.
- Sans module `queue`, un serveur presque plein peut refuser une partie du groupe.
