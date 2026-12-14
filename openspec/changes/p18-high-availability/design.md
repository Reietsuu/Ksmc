# Design

## Context

Le controller garde un état en mémoire qui suppose une instance unique : sauvegardes en cours, modules chargés, rapports
des bridges, limiteurs de connexion, réponse aux authentifications NATS, écritures sur `/data`. fabric8 fournit une élection
par Lease et le Role du chart autorise déjà les leases.

## Goals / Non-Goals

**Goals :** bascule automatique en moins de 30 s après une panne, en quelques secondes lors d'un arrêt normal ; jamais deux
actifs ; aucun effet sur les services en jeu ; aucun changement pour une installation à un réplica.
**Non-Goals :** actif/actif ; convertir un NATS existant sans perte.

## Decisions

1. **Actif/attente pour tout le processus**, pas seulement pour les reconcilers (option de JOSDK). Répartir l'API et les
   modules entre plusieurs actifs demanderait de partager tout l'état ci-dessus, pour un gain de charge inutile à cette
   échelle. Un controller en attente n'ouvre ni NATS, ni `/data`, ni module : en particulier il n'efface pas les écritures
   inachevées de l'actif (`removeUnfinishedWrites`).
2. **Lease `ksmc-controller`**, identité = nom du Pod : durée 15 s, abandon après 10 s sans renouvellement, essai toutes
   les 2 s. Un conteneur relancé dans le même Pod retrouve son verrou sans attendre. Arrêt normal : verrou rendu en
   dernier, après l'arrêt de tout le reste. **Perte du verrou : arrêt immédiat du processus** (`halt`), sans phase d'arrêt
   propre qui continuerait d'écrire pendant que le remplaçant démarre. Les horloges des nœuds doivent être synchronisées.
3. **Sans `KSMC_POD_NAME`** (hors cluster), pas d'élection.
4. **Trafic vers l'actif par label** : l'actif, une fois son serveur HTTP prêt, retire `ksmc.io/leader` des autres Pods puis
   le met sur le sien ; le Service et le ServiceMonitor l'exigent. *Écarté* : rendre les remplaçants « non prêts », car
   `helm --wait` et les mises à jour progressives n'aboutiraient jamais.
5. **Santé en attente** : petit serveur HTTP du JDK sur le même port. `/healthz` répond 200 ; `/readyz` répond 200 seulement si un
   autre actif est connu, donc un réplica unique n'est jamais déclaré prêt avant de l'être vraiment. Le reste : 503.
6. **Chart** : `Recreate` avec un réplica (inchangé), sinon `RollingUpdate` un Pod à la fois sans surplus, PodDisruptionBudget et
   répartition préférée par nœud. Passer de 0.3 à cette version puis à deux réplicas se fait en deux mises à jour : la
   0.3 ignore le verrou.
7. **Volume** : `storage.accessMode` (défaut `ReadWriteOnce`) et `storage.existingClaim`. Deux réplicas sur des nœuds différents
   exigent `ReadWriteMany`. Avec `ReadWriteOnce` le remplaçant ne protège que d'une panne du processus ; le chart
   l'affiche dans ses notes plutôt que de refuser, car c'est utile sur un cluster à un nœud.
8. **NATS** : `KSMC_NATS_REPLICAS` = taille du cluster NATS (5 au plus, limite de JetStream), 1 sans cluster. Le controller crée les streams
   et buckets avec ce nombre, et ajuste les existants. NATS ne reprend pas les données d'un serveur seul quand on active
   le cluster : à choisir à l'installation, documenté.
9. **Port inter-serveurs NATS protégé par mot de passe** (`route-password`, même Secret que les autres) : une liaison de cluster
   a tous les droits, un serveur de jeu pourrait sinon contourner les permissions de p16.
10. **Client Kubernetes laissé ouvert à l'arrêt de l'opérateur** (`closeClientOnStop(false)`) : JOSDK le fermait avant le
    rendu du verrou et la dernière écriture du journal d'audit.
11. **Test de bascule** : le processus actif est gelé (`SIGSTOP`) puis réveillé. Une suppression de Pod, même forcée, laisse le
    temps de rendre le verrou et ne simulerait pas une panne. Mesuré en local : 21 s après un gel, 6 s à l'arrêt normal.

## Risks / Trade-offs

- Sauvegarde, construction ou console en cours au moment d'une bascule : interrompue, comme lors d'un redémarrage.
- Nouvelles connexions à NATS refusées pendant la bascule (le controller les authentifie) : les clients réessaient.
- `service.deleted` n'est pas publié pour une suppression faite pendant la bascule (limite existante).
