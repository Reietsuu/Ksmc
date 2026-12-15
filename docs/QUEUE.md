# File d'attente

Le module intégré `queue` fait patienter les joueurs qui visent un serveur plein : ils restent où ils sont, voient leur position et sont
envoyés dès qu'une place se libère. La file est la même pour tous les proxies.

## Activer

```bash
helm upgrade ksmc deploy/helm/ksmc -n ksmc --reuse-values --set builtinModules.queue.enabled=true
```

Les services démarrés avant la mise à jour vers cette version doivent être redémarrés une fois, proxies compris.

## Comment ça marche

- Un joueur entre en file quand il vise un serveur plein, quelle que soit la voie : [panneau](SIGNS.md), `/server`, `/send`, plugin.
- La file est **par task** : pour `bedwars`, la première place libre sur n'importe quel `bedwars-N` ouvert convient.
- Tant que des joueurs attendent, un nouveau venu passe derrière eux, même si une place vient de se libérer.
- `/queue` affiche la position, `/queue leave` quitte la file. Elle prend aussi fin à la déconnexion ou en rejoignant un autre serveur de
  jeu ; revenir au lobby la conserve.
- Pas de file pour se connecter au réseau ni pour un serveur `fallback` (lobby) : le joueur n'aurait nulle part où attendre.

| Permission | Effet |
|---|---|
| `ksmc.queue.priority` | passe devant les joueurs sans cette permission |
| `ksmc.queue.bypass` | ignore la file ; utile seulement si le serveur accepte ce joueur même plein |

Ces permissions se donnent sur les proxies, par exemple avec le module [`permissions`](PERMISSIONS.md).

```bash
ksmc queue list     # qui attend, où et depuis quand (permission queue.read)
```

## Régler

```yaml
builtinModules:
  queue:
    enabled: true
    config:
      closedStates: [INGAME, ENDING]   # états dans lesquels un serveur ne prend plus personne
      positionMessage: "&eFile &f{task}&e : &f{position}&e/{size}"
      sendingMessage: "&aDirection &f{service}&a !"
```

## Si le controller s'arrête

Les joueurs gardent leur place : chaque proxy connaît les siens et les annonce de nouveau au controller suivant. Après 10 secondes sans
réponse, chaque proxy envoie lui-même ses joueurs vers les serveurs qui ont de la place ; l'ordre n'est alors garanti que proxy par proxy.

Après trois envois sans effet (serveur qui refuse le joueur), il sort de la file avec un message.
