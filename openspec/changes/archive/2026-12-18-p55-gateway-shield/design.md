# Design

## Decisions

1. **hostPort plutôt que hostNetwork** : le port du conteneur reste le même ; le CNI (portmap) fait le DNAT sans masquerade pour le
   trafic extérieur. Anti-affinité obligatoire par nœud et remplacement un à un (`maxSurge: 0`) : un port de nœud ne s'ouvre qu'une
   fois. Le Service passe en ClusterIP automatiquement : sur k3s, un LoadBalancer prendrait le même port (svclb).
2. **Filtre dans le répartiteur**, pas une NetworkPolicy : l'adresse source vue par le Pod est la bonne avec `hostPort` ou un load
   balancer `externalTrafficPolicy: Local`, et le répartiteur doit de toute façon lire l'en-tête PROXY. Les connexions hors liste sont
   fermées avant toute lecture ; un message de journal par minute au plus (pas d'inondation pendant une attaque).
3. **Liste TCPShield intégrée** (relevée le 18 décembre 2026) puis relue toutes les heures sur https://tcpshield.com/v4 : jamais
   vide au démarrage, même sans réseau sortant. Une lecture ratée ou vide garde la liste précédente.
4. **Plages littérales seulement** (pas de noms à résoudre) ; une plage invalide est refusée par le controller (événement
   `GatewayFailed` sur la task) et le répartiteur en place continue. Règle CEL : `shield` demande un fournisseur ou une plage.
5. Avec `shield`, l'en-tête PROXY est toujours lu, même sans `expose.proxyProtocol`. L'empreinte des proxies ne change pas : ils
   reçoivent déjà le PROXY protocol du répartiteur.
