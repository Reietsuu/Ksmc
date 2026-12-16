# Design

1. **Un avertissement est une sanction** (`WARN`) : même historique, même expiration. Il s'ajoute aux précédents au lieu de les remplacer.
2. **Rang = priorité du groupe** du module `permissions`, déjà connue du réseau. La vérification est faite par le module, qui connaît l'UUID
   visé. Un joueur sans rang particulier reste sanctionnable par tout modérateur ; sans module `permissions`, personne n'a de rang.
3. **Console, API et CLI non limitées** par la hiérarchie : elles ont leurs propres droits et servent de recours.
4. **Signalements publiés sans leur auteur** dans le bucket signé, comme les sanctions : tous les services le lisent. L'auteur est visible dans
   le dashboard et la CLI.
5. **Annonce seulement si récent** (30 s) : un proxy qui démarre ne réannonce pas d'anciens signalements.
6. **Anti-abus** : un signalement par joueur toutes les 30 s, un seul en attente par cible, 500 en attente au plus.
