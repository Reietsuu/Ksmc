#!/usr/bin/env bash
# Multi-cluster (docs/MULTICLUSTER.md) sur deux clusters kind éphémères : A principal (NATS ouvert en NodePort, proxy), B membre
# (NATS de A, lobby). Plages de Pods distinctes et routes entre les nœuds : adresses des Pods joignables d'un cluster à l'autre.
# Vérifie que le lobby de B démarre (jeton de son Pod accepté par A via B), que le proxy de A l'enregistre, et qu'un joueur (bot,
# protocole 1.8) entré par le proxy de A arrive sur le lobby de B.
# Usage : scripts/e2e-multicluster.sh [--keep]
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"
KEEP=false; [[ "${1:-}" == --keep ]] && KEEP=true
TAG=mc
NS=ksmc
A=ksmc-mc-a; B=ksmc-mc-b
scripts/tools.sh >/dev/null
export PATH="$ROOT/.tools/bin:$PATH"
# Kubeconfig à part : les contextes des deux clusters n'entrent pas dans ~/.kube/config.
export KUBECONFIG="$ROOT/.tools/kubeconfig-mc"

step() { printf '\n\033[1;34m==> Multi-cluster : %s\033[0m\n' "$*"; }
ka() { kubectl --context "kind-$A" -n "$NS" "$@"; }
kb() { kubectl --context "kind-$B" -n "$NS" "$@"; }
fail() {
  echo "ÉCHEC MULTI-CLUSTER : $*" >&2
  for c in A B; do
    echo "--- cluster $c" >&2
    if [[ $c == A ]]; then f=ka; else f=kb; fi
    $f get pods,mcsvc -o wide >&2 || true
    $f logs deploy/ksmc-controller --tail=80 >&2 || true
  done
  exit 1
}
until_ok() { local limit=$((SECONDS + $1)) what=$2; shift 2; until "$@" >/dev/null 2>&1; do [[ $SECONDS -lt $limit ]] || fail "$what"; sleep 2; done; }
cleanup() { $KEEP || kind delete clusters "$A" "$B" >/dev/null 2>&1 || true; }
trap cleanup EXIT

step "Clusters kind"
for c in "$A:10.244.0.0/16:10.96.0.0/16" "$B:10.245.0.0/16:10.97.0.0/16"; do
  IFS=: read -r name pods svcs <<<"$c"
  kind get clusters | grep -qx "$name" || kind create cluster --name "$name" --wait 120s --config - >/dev/null <<YAML
kind: Cluster
apiVersion: kind.x-k8s.io/v1alpha4
networking: {podSubnet: "$pods", serviceSubnet: "$svcs"}
YAML
done
ipa=$(docker inspect -f '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}' "$A-control-plane")
ipb=$(docker inspect -f '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}' "$B-control-plane")
docker exec "$A-control-plane" ip route replace 10.245.0.0/16 via "$ipb"
docker exec "$B-control-plane" ip route replace 10.244.0.0/16 via "$ipa"

step "Images"
./gradlew -q :ksmc-controller:installDist :ksmc-wrapper:jar
docker build -q -f docker/controller.Dockerfile -t "ghcr.io/reietsuu/ksmc-controller:$TAG" . >/dev/null
images=("ghcr.io/reietsuu/ksmc-controller:$TAG")
for java in 8 21 25; do
  docker build -q -f docker/runtime.Dockerfile --build-arg JAVA_VERSION="$java" -t "ghcr.io/reietsuu/ksmc-runtime:$TAG-java$java" . >/dev/null
  images+=("ghcr.io/reietsuu/ksmc-runtime:$TAG-java$java")
done
for c in "$A" "$B"; do kind load docker-image --name "$c" "${images[@]}" >/dev/null; done

common=(--skip-crds --set controller.image.tag="$TAG" --set controller.image.pullPolicy=Never --set runtime.image.tag="$TAG"
  --set minecraft.acceptEula=true --wait --timeout 6m)
helm dependency update deploy/helm/ksmc >/dev/null

step "Cluster principal A"
kubectl --context "kind-$A" apply --server-side -f deploy/helm/ksmc/crds/ >/dev/null
helm --kube-context "kind-$A" upgrade --install ksmc deploy/helm/ksmc -n "$NS" --create-namespace \
  --set cluster.name=mc-a --set cluster.role=primary "${common[@]}" >/dev/null || fail "installation de A"
ka patch svc ksmc-nats -p '{"spec":{"type":"NodePort"}}' >/dev/null
port=$(ka get svc ksmc-nats -o jsonpath='{.spec.ports[?(@.port==4222)].nodePort}')

step "Cluster membre B"
kubectl --context "kind-$B" apply --server-side -f deploy/helm/ksmc/crds/ >/dev/null
kubectl --context "kind-$B" create namespace "$NS" --dry-run=client -o yaml | kubectl --context "kind-$B" apply -f - >/dev/null
for s in ksmc-nats-auth ksmc-signing-key; do
  ka get secret "$s" -o json | jq 'del(.metadata.uid,.metadata.resourceVersion,.metadata.creationTimestamp,.metadata.ownerReferences,.metadata.annotations,.metadata.labels)' \
    | kb apply -f - >/dev/null
done
helm --kube-context "kind-$B" upgrade --install ksmc deploy/helm/ksmc -n "$NS" \
  --set cluster.name=mc-b --set cluster.role=member --set nats.enabled=false --set nats.externalUrl="nats://$ipa:$port" \
  --set nats.externalAuth.controllerUser=controller "${common[@]}" >/dev/null || fail "installation de B"
announced() { kb logs deploy/ksmc-controller | grep -q "annoncé au cluster principal"; }
until_ok 120 "B ne s'est pas annoncé" announced

step "Proxy dans A, lobby dans B"
ka apply -f - >/dev/null <<'YAML'
apiVersion: ksmc.io/v1
kind: ServiceTask
metadata: {name: mca-proxy}
spec:
  environment: proxy
  software: {name: velocity, version: latest}
  memoryMb: 512
  minServiceCount: 1
  bridge: {forwarding: legacy}   # joueurs 1.8 (bot) : forwarding BungeeCord
  properties: {ksmc.online-mode: "false"}
  expose: {type: ClusterIP}
YAML
kb apply -f - >/dev/null <<'YAML'
apiVersion: ksmc.io/v1
kind: ServiceTask
metadata: {name: mcb-lobby}
spec:
  environment: server
  software: {name: paper, version: "1.8.8"}
  memoryMb: 1024
  minServiceCount: 1
  bridge: {forwarding: legacy}
  fallback: {enabled: true, priority: 10}
YAML
running() { [[ "$($1 get mcsvc "$2" -o jsonpath='{.status.phase}')" == Running ]]; }
until_ok 600 "lobby de B pas Running (jeton refusé par A ?)" running kb mcb-lobby-1
until_ok 300 "proxy de A pas Running" running ka mca-proxy-1
address=$(kb get mcsvc mcb-lobby-1 -o jsonpath='{.status.address}')
registered() { ka logs mca-proxy-1 -c server | grep -q "serveur ajouté : mcb-lobby-1 ($address)"; }
until_ok 120 "le proxy de A n'a pas enregistré le lobby de B ($address)" registered
reach() { ka exec mca-proxy-1 -c server -- bash -c "timeout 5 bash -c '</dev/tcp/${address%:*}/${address#*:}'"; }
until_ok 60 "le proxy de A ne joint pas le lobby de B" reach

step "Un joueur entre par A et arrive dans B"
kind get kubeconfig --name "$A" > "$ROOT/.tools/kubeconfig-mc-a"
KUBECONFIG="$ROOT/.tools/kubeconfig-mc-a" KSMC_NAMESPACE="$NS" KSMC_MULTICLUSTER_PROXY=mca-proxy-1 \
  ./gradlew -q :ksmc-e2e:test -Pe2e -Pe2eOnly=MultiClusterE2eTest --rerun-tasks || fail "le joueur n'est pas arrivé dans B"
joined() { kb logs mcb-lobby-1 -c server | grep -q "Voyageur.* logged in"; }
until_ok 30 "le lobby de B n'a pas vu le joueur" joined
echo "Multi-cluster : lobby de B ($address) accepté par le NATS de A, enregistré par le proxy de A ; un joueur entré par A y joue"
