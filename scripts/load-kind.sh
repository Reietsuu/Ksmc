#!/usr/bin/env bash
# Essai de charge sur un cluster kind éphémère : vrais controller, NATS et API Kubernetes, Pods de service simulés par kwok,
# un vrai bridge par service. Prévoir 6 Go de mémoire libre et une quinzaine de minutes.
# Usage : scripts/load-kind.sh [--keep]
# Réglages : KSMC_LOAD_SERVERS (200), KSMC_LOAD_PROXIES (4), KSMC_LOAD_PLAYERS (2000), KSMC_LOAD_HOLD (120 s)
#            KSMC_LOAD_WORKERS (0) : controllers workers qui se partagent les réconciliations (docs/HA.md)
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"
CLUSTER=ksmc-load
KWOK_VERSION=v0.8.0
TAG=load
KEEP=false; [[ "${1:-}" == --keep ]] && KEEP=true
scripts/tools.sh >/dev/null
export PATH="$ROOT/.tools/bin:$PATH"
export KUBECONFIG="$ROOT/.tools/kubeconfig-$CLUSTER"
export KSMC_NAMESPACE=ksmc

step() { printf '\n\033[1;34m==> %s\033[0m\n' "$*" >&2; }
cleanup() {
  local code=$?
  if [[ $code -ne 0 && -f "$KUBECONFIG" ]]; then
    kubectl -n ksmc get pods 2>/dev/null | grep -v '^load-' >&2 || true
    kubectl -n ksmc logs -l app.kubernetes.io/component=controller --tail=80 >&2 || true
  fi
  if [[ "$KEEP" == false ]]; then kind delete cluster --name "$CLUSTER" >/dev/null 2>&1 || true; rm -f "$KUBECONFIG"; fi
  exit $code
}
trap cleanup EXIT

step "Cluster et images"
kind get clusters 2>/dev/null | grep -qx "$CLUSTER" || kind create cluster --name "$CLUSTER" --wait 120s >/dev/null
kind export kubeconfig --name "$CLUSTER" >/dev/null 2>&1
./gradlew -q :ksmc-controller:installDist :ksmc-wrapper:jar :ksmc-e2e:loadClasses
docker build -q -f docker/controller.Dockerfile -t "ghcr.io/reietsuu/ksmc-controller:$TAG" . >/dev/null
kind load docker-image --name "$CLUSTER" "ghcr.io/reietsuu/ksmc-controller:$TAG" >/dev/null 2>&1

step "Nœuds simulés (kwok $KWOK_VERSION)"
for f in kwok.yaml stage-fast.yaml; do
  kubectl apply --server-side -f "https://github.com/kubernetes-sigs/kwok/releases/download/$KWOK_VERSION/$f" >/dev/null
done
kubectl -n kube-system rollout status deployment/kwok-controller --timeout=180s >/dev/null
for i in 1 2 3 4 5; do
  kubectl apply -f - >/dev/null <<YAML
apiVersion: v1
kind: Node
metadata:
  name: kwok-$i
  annotations: {kwok.x-k8s.io/node: fake, node.alpha.kubernetes.io/ttl: "0"}
  labels: {type: kwok, kubernetes.io/hostname: kwok-$i, kubernetes.io/os: linux}
spec:
  taints: [{key: kwok.x-k8s.io/node, value: fake, effect: NoSchedule}]
status:
  allocatable: {cpu: "1000", memory: 4Ti, pods: "1000"}
  capacity: {cpu: "1000", memory: 4Ti, pods: "1000"}
YAML
done

step "Installation du chart"
helm dependency update deploy/helm/ksmc >/dev/null
kubectl apply --server-side -f deploy/helm/ksmc/crds/ >/dev/null
helm upgrade --install ksmc deploy/helm/ksmc -n ksmc --create-namespace --skip-crds --set controller.image.tag="$TAG" \
  --set controller.image.pullPolicy=Never --set minecraft.acceptEula=true \
  --set controller.workers="${KSMC_LOAD_WORKERS:-0}" --wait --timeout 5m >/dev/null
# Accès direct par le nœud kind (réseau Docker local), sans port sur la machine.
expose() { # <service> <port>
  kubectl -n ksmc get service "$1-load" >/dev/null 2>&1 || kubectl -n ksmc expose service "$1" --name "$1-load" --type NodePort --port "$2" >/dev/null
  kubectl -n ksmc get service "$1-load" -o jsonpath='{.spec.ports[0].nodePort}'
}
NODE=$(docker inspect -f '{{(index .NetworkSettings.Networks "kind").IPAddress}}' "$CLUSTER-control-plane")
api=$(expose ksmc-controller 8080); nats=$(expose ksmc-nats 4222)
export KSMC_LOAD_API="http://$NODE:$api" KSMC_LOAD_NATS="nats://$NODE:$nats"

step "Essai"
./gradlew -q :ksmc-e2e:loadTest
