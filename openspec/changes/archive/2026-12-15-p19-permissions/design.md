# Design

## Context

Un module s'exécute dans le controller ; les permissions se vérifient des milliers de fois par seconde dans les serveurs, sur
le thread principal. La réponse doit donc venir de la mémoire locale, et survivre à une coupure du controller ou de NATS.

## Decisions

1. **Le module fait autorité, NATS diffuse.** Données dans le dossier du module (volume du controller, un fichier par joueur,
   écriture atomique), recopiées dans le bucket `permissions` à chaque activation et modification. Un NATS recréé (passage en
   cluster, voir p18) se re-remplit donc seul. Écarté : NATS comme seule source ; CRDs (un objet par joueur charge l'API).
2. **Entrées signées par le controller** (ECDSA P-256 : fourni par Java 8, sans dépendance ; clé privée dans le Secret
   `ksmc-signing-key`, clé publique dans les Pods). Interdire l'écriture ne suffit pas : essai à l'appui, un service fait écrire
   NATS à sa place en demandant une lecture directe dont la réponse part vers le bucket (limite connue de p16). La signature
   couvre le bucket, la clé et une date croissante ; les bridges écartent le reste, et le module rétablit toute entrée altérée.
3. **Calcul dans le bridge**, depuis un cache local complet des groupes et des joueurs ayant des données. Classe pure dans
   `ksmc-wire`, la même pour le module (« pourquoi ce joueur a-t-il ce droit ? ») et les bridges.
4. **Résolution** : les entrées du joueur d'abord, puis ses groupes (directs, hérités, par défaut) par priorité décroissante ;
   la première source qui se prononce décide. Dans une source : la plus précise gagne (`a.b` > `a.*` > `*`), puis la portée
   task, puis le refus. Personne ne se prononce → la plateforme garde son comportement (op, défauts des plugins).
5. **Cohabitation** : Velocity et BungeeCord passent par leurs événements ; Bukkit remplace l'objet `perm` du joueur, comme les
   autres plugins de permissions, car l'API ne sait pas exprimer un joker. Champ introuvable → avertissement, serveur intact.
   Ne pas utiliser avec un autre plugin de permissions.
6. **Désactivation** : l'arrêt du controller appelle aussi `onDisable`. Le bucket n'est vidé que si la ressource `KsmcModule`
   est supprimée ou désactivée ; un redémarrage ou une bascule ne retire aucun droit.
7. **Joueur désigné par nom** : joueurs connectés, puis joueurs déjà enregistrés ; sinon l'UUID est demandé. Pas d'appel à
   Mojang (service externe, et faux en mode hors ligne).
8. **Durée limitée** évaluée par chaque serveur à l'heure de la vérification : pas de message à l'expiration.
9. **Bukkit : installation à `PlayerJoinEvent`**, et non `PlayerLoginEvent` dont l'écoute désactive des fonctions des Paper
   récents. Un plugin qui vérifie un droit pendant la connexion (place réservée) ne voit donc pas encore ceux du réseau.
10. **Permissions parentes déclarées par un plugin** (`plugin.yml`) non développées : accorder la permission voulue ou un joker.

## Risks / Trade-offs

- Qui a `permissions.write` peut donner tous les droits en jeu : à réserver aux administrateurs (documenté).
- Cache pas encore reçu au démarrage d'un service : aucun droit accordé, comportement de la plateforme.
- Module retiré pendant que le controller est arrêté : le bucket garde le dernier état (documenté).
