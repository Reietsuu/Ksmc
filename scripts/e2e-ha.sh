#!/usr/bin/env bash
# Haute disponibilité sur un cluster kind déjà créé par e2e-kind.sh (images chargées, CRDs installées) : deux controllers
# et trois NATS dans un namespace neuf, puis gel du controller actif, arrêt normal et perte d'un NATS.
# Usage : KSMC_CLUSTER=ksmc scripts/e2e-ha.sh
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"
CLUSTER=${KSMC_CLUSTER:-ksmc}
NAMESPACE=ksmc-ha
TAG=${KSMC_TAG:-e2e}
export PATH="$ROOT/.tools/bin:$PATH"
export KUBECONFIG="$ROOT/.tools/kubeconfig-$CLUSTER"

step() { printf '\n\033[1;34m==> HA : %s\033[0m\n' "$*"; }
k() { kubectl -n "$NAMESPACE" "$@"; }
fail() {
  echo "ÉCHEC HA : $*" >&2
  k get pods,lease,mcsvc -o wide >&2 || true
  for p in $(k get pod -l app.kubernetes.io/component=controller -o name); do echo "--- $p" >&2; k logs "$p" --tail=60 >&2 || true; done
  k logs ksmc-nats-0 -c nats --tail=30 >&2 || true
  exit 1
}
# until_ok <secondes> <description> <commande...>
until_ok() {
  local limit=$((SECONDS + $1)) what=$2; shift 2
  until "$@" >/dev/null 2>&1; do
    [[ $SECONDS -lt $limit ]] || fail "$what"
    sleep 1
  done
}
leader() { k get pod -l ksmc.io/leader=true -o jsonpath='{.items[*].metadata.name}'; }
# Requête depuis un Pod de service, par le Service : le même chemin que les wrappers. Comme eux (InternalClient), 10 s au plus par essai :
# sans cela, une connexion ouverte pendant le relais peut rester bloquée plus de 2 min et épuiser à elle seule le délai de until_ok.
ready_by_service() {
  k exec failover-1 -c server -- timeout 10 bash -c 'exec 3<>/dev/tcp/ksmc-controller/8080
    printf "GET /readyz HTTP/1.0\r\n\r\n" >&3; timeout 5 cat <&3' | grep -q '"ready":true'
}
service_phase() { [[ "$(k get mcsvc "$1" -o jsonpath='{.status.phase}')" == Running ]]; }
new_leader() { local l; l=$(leader); [[ -n "$l" && "$l" != "$1" && "$l" != *" "* ]]; }

step "Installation (2 controllers, 3 NATS)"
# kind n'a pas de volume ReadWriteMany : un seul nœud, donc ReadWriteOnce suffit ici.
helm upgrade --install ksmc deploy/helm/ksmc -n "$NAMESPACE" --create-namespace --skip-crds \
  -f deploy/helm/ksmc/values-ha.yaml --set storage.accessMode=ReadWriteOnce \
  --set controller.image.tag="$TAG" --set controller.image.pullPolicy=Never \
  --set runtime.image.tag="$TAG" --set minecraft.acceptEula=true --wait --timeout 6m >/dev/null || fail "installation"
k rollout status statefulset/ksmc-nats --timeout=180s >/dev/null || fail "cluster NATS"
[[ "$(k get pod -l app.kubernetes.io/component=controller --field-selector=status.phase=Running -o name | wc -l)" == 2 ]] || fail "deux controllers attendus"
# Sans sonde de vie : elle tue un conteneur muet après 20 à 30 s, parfois avant que l'ancien actif gelé plus bas ait pu s'arrêter de lui-même.
k patch deployment ksmc-controller --type json \
  -p '[{"op":"remove","path":"/spec/template/spec/containers/0/livenessProbe"}]' >/dev/null || fail "sonde de vie non retirée"
k rollout status deployment/ksmc-controller --timeout=180s >/dev/null || fail "controllers sans sonde de vie"
two_controllers() { [[ "$(k get pod -l app.kubernetes.io/component=controller -o name | wc -l)" == 2 ]]; }
until_ok 60 "anciens controllers encore présents" two_controllers
until_ok 60 "aucun actif" new_leader ""

step "Un service en marche"
k apply -f - >/dev/null <<'YAML'
apiVersion: ksmc.io/v1
kind: ServiceTask
metadata: {name: failover}
spec:
  environment: proxy
  software: {name: velocity, version: latest}
  memoryMb: 512
  minServiceCount: 1
YAML
until_ok 480 "failover-1 n'est pas Running" service_phase failover-1
until_ok 30 "API injoignable par le Service" ready_by_service
SERVICE_UID=$(k get pod failover-1 -o jsonpath='{.metadata.uid}')

step "Port inter-serveurs NATS fermé aux services"
answer=$(k exec failover-1 -c server -- bash -c 'exec 3<>/dev/tcp/ksmc-nats-0.ksmc-nats-headless/6222
  printf "CONNECT {\"verbose\":false,\"name\":\"intrus\"}\r\nPING\r\n" >&3; timeout 5 cat <&3' || true)
grep -qi "authorization violation" <<<"$answer" || fail "liaison NATS acceptée sans mot de passe : ${answer:0:300}"

step "Controller actif gelé, puis réveillé"
# Une suppression de Pod, même forcée, laisse le temps de rendre le verrou. Geler le processus simule un nœud perdu ; au
# réveil, l'ancien actif se croit encore aux commandes et doit s'arrêter de lui-même.
OLD=$(leader); NODE="$CLUSTER-control-plane"
restarts() { k get pod "$OLD" -o jsonpath='{.status.containerStatuses[0].restartCount}'; }
BEFORE=$(restarts)
CONTAINER=$(docker exec "$NODE" crictl ps -q --label "io.kubernetes.pod.name=$OLD" --name controller)
PID=$(docker exec "$NODE" crictl inspect -o go-template --template '{{.info.pid}}' "$CONTAINER")
START=$SECONDS
docker exec "$NODE" kill -STOP "$PID"
until_ok 60 "pas de relais après le gel de $OLD" new_leader "$OLD"
until_ok 60 "API indisponible après le relais" ready_by_service
echo "relais de $OLD par $(leader) en $((SECONDS - START)) s"
NEW=$(leader)
docker exec "$NODE" kill -CONT "$PID"
restarted() { [[ "$(restarts)" -gt "$BEFORE" ]]; }
until_ok 60 "l'ancien actif $OLD ne s'est pas arrêté au réveil" restarted
logs=$(k logs "$OLD" --previous)
grep -q "Verrou ksmc-controller perdu" <<<"$logs" || fail "$OLD arrêté pour une autre raison"
[[ "$(leader)" == "$NEW" ]] || fail "l'ancien actif a repris le trafic : $(leader)"

step "Arrêt normal du controller actif"
k rollout status deployment/ksmc-controller --timeout=120s >/dev/null || fail "remplaçant non recréé"
OLD=$(leader); START=$SECONDS
k delete pod "$OLD" --wait=false >/dev/null
# Verrou rendu, pas expiré (15 s) : le Lease change de main tout de suite.
other_holder() { local h; h=$(k get lease ksmc-controller -o jsonpath='{.spec.holderIdentity}'); [[ -n "$h" && "$h" != "$OLD" ]]; }
until_ok 10 "verrou non rendu à l'arrêt normal de $OLD" other_holder
echo "verrou repris en $((SECONDS - START)) s"
until_ok 60 "pas de relais après l'arrêt de $OLD" new_leader "$OLD"
until_ok 60 "API indisponible après l'arrêt" ready_by_service
echo "relais de $OLD par $(leader) en $((SECONDS - START)) s"

step "Perte d'un serveur NATS"
k delete pod ksmc-nats-0 --grace-period=0 --force >/dev/null 2>&1
until_ok 60 "controller non prêt après la perte d'un NATS" ready_by_service

step "Le controller travaille toujours"
k patch mctask failover --type merge -p '{"spec":{"minServiceCount":2}}' >/dev/null
until_ok 300 "failover-2 n'est pas Running" service_phase failover-2
[[ "$(k get pod failover-1 -o jsonpath='{.metadata.uid}')" == "$SERVICE_UID" ]] || fail "failover-1 redémarré par la bascule"
[[ "$(leader | wc -w)" == 1 ]] || fail "plusieurs actifs : $(leader)"

step "Nettoyage"
k delete mctask --all >/dev/null
helm uninstall ksmc -n "$NAMESPACE" >/dev/null
kubectl delete namespace "$NAMESPACE" --wait=false >/dev/null
echo "haute disponibilité : OK"
