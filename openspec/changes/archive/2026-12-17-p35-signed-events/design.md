# Design

## Context

La feuille de route prévoyait des comptes NATS séparés. Essai fait sur NATS 2.15.1 : ils empêchent bien d'écrire dans un stream par
lecture directe (`DIRECT.GET`), la réponse restant dans le compte du demandeur. Ils ont été écartés :

- les consommateurs livrent dans le compte qui possède le stream : il faudrait exporter et réimporter, service par service, les sujets
  de livraison, les channels, les commandes et les rapports ;
- un consommateur peut toujours livrer aux abonnés de ce compte : les contrôles de `Origin` resteraient nécessaires ;
- un NATS externe n'en profiterait pas, sauf à imposer la même configuration à son administrateur.

## Decisions

1. **Signer, dans le transport.** `NatsMessaging` signe et vérifie avec la clé `ksmc-signing-key` ; bridges, modules et API n'ont rien à
   faire. Les Pods reçoivent déjà la clé publique (`KSMC_SIGNING_KEY`).
2. **Événements : signature dans un en-tête** (`Ksmc-Signature`). Le JSON ne change pas : un ancien bridge lit toujours l'événement. La
   signature couvre le type, la date et le contenu.
3. **Rejeu d'un événement.** Un vrai événement peut être recopié. Il est écarté si sa signature a plus de 2 min d'écart avec son arrivée
   dans le stream, ou si l'abonné l'a déjà reçu. Les deux dates sont relues dans le message : un abonnement qui reprend plus tôt marche.
4. **Bucket `services` : champ `signed` ajouté au JSON**, qui contient la valeur signée entière. Un ancien bridge ignore ce champ ; un
   nouveau ne lit que lui. *Écarté* : la valeur signée seule, illisible pour les services déjà démarrés.
5. **Suppression signée.** Le marqueur de suppression de NATS est falsifiable : le controller écrit à la place une entrée signée vide,
   en phase `Stopped` pour les anciens bridges. Elle expire avec le TTL du bucket (60 s). Les nouveaux bridges ignorent le marqueur.
6. **Sans clé publique, pas de vérification.** Un Pod créé avant la v0.5 n'a pas la clé mais peut recevoir un bridge récent.

## Risks / Trade-offs

- **Horloges** : plus de 2 min d'écart entre controller et NATS font écarter les événements ; un avertissement le signale.
- **Mise à jour** : les événements publiés avant elle (1 h au plus) ne sont plus rejouables.
- **Rejeu pour un nouveau proxy** : l'entrée d'un service supprimé peut être recopiée pour un proxy qui démarre ensuite. Elle pointe vers
  l'ancienne adresse du service, jamais vers une adresse choisie.
- **Rejeu pour un nouvel abonné** : un abonné connecté entre un événement et sa copie accepte la copie, pendant 2 min au plus. Le contenu
  reste celui signé par le controller.
- **Déni de service** : une entrée écrasée revient au rapport suivant (5 s) ; les bridges déjà connectés gardent la bonne entre-temps.
