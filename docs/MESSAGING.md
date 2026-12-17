# Messagerie Ksmc

La messagerie relie le controller, ses modules, les wrappers et les plugins des serveurs/proxies.
Transport par défaut : **NATS** (JetStream pour les événements et le stockage clé-valeur), derrière
l'interface `MessagingTransport` de `ksmc-wire` (remplaçable par un module).

## Concepts

| Concept | Usage | Garantie |
|---|---|---|
| **Channel** | messages applicatifs (`chat`, `party`, `shop`...) avec ciblage | au plus une fois |
| **Requête/réponse** | question à un ou plusieurs composants, première réponse gagnante | timeout (défaut 5 s) |
| **Événements cloud** | ce qui se passe (`service.ready`, `player.login`, `module.x.y`) | conservés 1 h, rejouables |
| **Clé-valeur** | état partagé (compteurs, files, sessions) | révisions, comparer-et-écrire, TTL |
| **Commandes console** | controller → wrapper d'un service (stdin du serveur) | accusé de réception |

Tout est **isolé par namespace Kubernetes**.

## Ciblage

| Cible | Reçu par |
|---|---|
| `all` | tous les composants abonnés au channel |
| `service:<nom>` | ce service |
| `task:<nom>` | les services de cette task |
| `environment:proxy` / `environment:server` | tous les proxies / tous les serveurs |
| `controller` | le controller et ses modules |

## Sujets NATS

| Sujet | Contenu |
|---|---|
| `ksmc.<ns>.ch.<channel>.all` | message de channel pour tous |
| `ksmc.<ns>.ch.<channel>.service.<nom>` / `.task.<nom>` / `.env.<env>` / `.controller` | message ciblé |
| `ksmc.<ns>.ev.<type>` | événement (stream JetStream `KSMC_EVENTS_<NS>`) |
| `ksmc.<ns>.cmd.<service>` | commande console (requête, réponse `ok` ou `error: ...`) |
| bucket `ksmc_<ns>_<nom>` | stockage clé-valeur (bucket `shared` créé par défaut) |

Noms de channels, tasks et services : lettres, chiffres, `_` et `-`.

## Format (JSON, version 1)

Message de channel :

```json
{"v": 1, "id": "…", "channel": "chat", "message": "broadcast",
 "data": {"text": "Bonjour"}, "sender": {"type": "SERVICE", "name": "lobby-1"},
 "target": {"type": "TASK", "name": "bedwars"}, "timestamp": 1760000000000}
```

Événement :

```json
{"v": 1, "id": "…", "type": "service.ready", "namespace": "prod", "subject": "lobby-1",
 "task": "lobby", "environment": "server", "data": {"name": "lobby-1", "spec": {…}, "status": {…}},
 "timestamp": 1760000000000}
```

Les champs inconnus sont ignorés : un composant plus ancien lit les messages d'un composant plus récent.

## Événements publiés par le controller

| Type | Quand | `data` |
|---|---|---|
| `service.created` | premier traitement d'un service | instantané du service |
| `service.phase-changed` | à chaque changement de phase | instantané + `from`, `to` |
| `service.ready` | le service atteint `Running` | instantané (adresse comprise) |
| `service.stopped` | `Stopped` ou `Failed` | instantané |
| `service.deleted` | service supprimé, quelle que soit l'origine (task, API, CLI, `kubectl delete`) | instantané |
| `service.frozen` | le chien de garde d'un proxy l'a déclaré figé (il va redémarrer) | instantané + `reason` |
| `task.updated` | la configuration effective d'une task change | la task |
| `task.degraded` | la task passe en crash-loop | la task |

Les modules publient sous leur préfixe : `module.<id>.<nom>`.

## Utilisation en Java

```java
MessagingTransport messaging = …; // fourni par Ksmc aux modules (p06) et aux plugins (plugin-api)

// Écouter un channel
messaging.channels().subscribe("party", msg -> {
    Invite invite = msg.data(Invite.class);
    return null;                         // ou une réponse si l'émetteur fait une requête
});

// Envoyer à une task
messaging.channels().send(ChannelMessage.of("party", "invite")
        .target(Target.task("bedwars")).data(new Invite("Steve")));

// Requête avec réponse
messaging.channels().request(ChannelMessage.of("shop", "price?").target(Target.service("shop-1")), 2000)
        .thenAccept(reply -> System.out.println(reply.data));

// Événements, avec reprise après redémarrage
messaging.events().subscribe(EventFilter.type("service.*").environment("server").sinceSequence(lastSeq),
        event -> lastSeq = event.sequence);

// Clé-valeur
KeyValueApi kv = messaging.keyValue("shared");
long rev = kv.update("games-played", "1".getBytes(UTF_8), 0);   // 0 = la clé ne doit pas exister
kv.update("games-played", "2".getBytes(UTF_8), rev);            // MessagingException "Conflict" si modifiée entre-temps
```

## Sécurité

- Le compte `controller` a tous les droits (mot de passe aléatoire dans le Secret `ksmc-nats-auth`).
- Chaque **service** se connecte avec le jeton Kubernetes de son Pod. NATS demande au controller de le vérifier
  (*auth callout*, clé dans le Secret `ksmc-nats-callout`) et n'accorde que les sujets de ce service :

| Un service peut… | Serveur | Proxy |
|---|---|---|
| publier son propre rapport (`report.<service>`) | oui | oui |
| adresser une demande à un module en son nom (`mreq.<module>.<service>`) | oui | oui |
| publier ses événements joueurs (`pev.<service>.*`), écrire le bucket `players`, faire une annonce | non | oui |
| recevoir ses propres commandes, actions joueurs, messages de channel et réponses | oui | oui |
| envoyer des messages de channel et des actions joueurs, écrire le bucket `shared` | oui | oui |
| lire les événements cloud et les buckets `shared`, `services`, `players`, `permissions`, `signs`, `sanctions`, `queue`, `tablist`, `party` | oui | oui |

Tout le reste est refusé. Les nouvelles connexions ont besoin du controller : s'il est arrêté, les services déjà
connectés continuent, les autres réessaient jusqu'à son retour.

**Mise à jour depuis la v0.2** : les services déjà démarrés gardent l'ancien compte partagé `service` jusqu'à leur
redémarrage. Une fois tous les services redémarrés, changer son mot de passe le neutralise :

```bash
kubectl -n ksmc patch secret ksmc-nats-auth -p "{\"stringData\":{\"service-password\":\"$(openssl rand -hex 24)\"}}"
kubectl -n ksmc rollout restart statefulset/ksmc-nats
```

**NATS externe** (`nats.enabled=false`) : les services partagent le compte `nats.externalAuth.serviceUser`, sans
isolation entre eux.

**Limites connues** :

- NATS limite qui publie, mais un plugin malveillant peut faire relayer un message par JetStream ou par un composant
  qui répond à une requête. Les commandes console, rapports, annonces et actions joueurs écartent ces messages. Les
  événements cloud et les buckets `services`, `permissions`, `signs`, `sanctions`, `queue`, `tablist` et `party` sont signés
  par le controller : ce qui est faux, altéré ou rejoué est ignoré. Le bucket `players` est signé par chaque proxy, avec une clé créée à son
  démarrage et publiée dans `services`.
- **Proxies démarrés avant la v0.10** : ils ne signent pas, et leurs entrées sont acceptées telles quelles. Les redémarrer après la mise à jour.
- Un client NATS externe à Ksmc lit les événements sans vérifier leur signature (en-tête `Ksmc-Signature`).
- Les horloges du controller, des proxies et de NATS doivent concorder à 2 minutes près, sinon les événements ou les joueurs sont ignorés
  (avertissement `event ignored` ou `player entry ignored` dans le journal).
- Le champ `sender` d'un message de channel est déclaré par l'émetteur : ne pas s'y fier pour accorder un droit.
- Un proxy peut écrire toutes les entrées du bucket `players`, mais seulement en son propre nom.

- L'isolation entre namespaces repose sur les sujets ; pour des locataires mutuellement
hostiles, utiliser des installations NATS séparées (`nats.enabled=false`, `nats.externalUrl`).

## Envoyer une commande à la main

```bash
kubectl -n ksmc port-forward svc/ksmc-nats 4222 &
PASS=$(kubectl -n ksmc get secret ksmc-nats-auth -o jsonpath='{.data.controller-password}' | base64 -d)
nats --server nats://controller:$PASS@127.0.0.1:4222 req -H Ksmc-Command:1 ksmc.ksmc.cmd.lobby-1 "say Bonjour"
```
