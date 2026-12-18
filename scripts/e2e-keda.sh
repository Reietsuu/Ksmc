#!/usr/bin/env bash
# KEDA pilote une task Ksmc par sa sous-ressource scale, avec le nombre de joueurs lu sur l'API REST (docs/USAGE.md, « Autoscaling avec KEDA »).
# Prérequis : Ksmc installé dans $NAMESPACE, mot de passe admin $KSMC_PASSWORD, CLI ksmc construite (installDist).
set -euo pipefail
cd "$(dirname "$0")/.."
NAMESPACE=${NAMESPACE:-ksmc}
KEDA_VERSION=2.21.2
API=http://localhost:18081
export PATH="$PWD/ksmc-cli/build/install/ksmc/bin:$PATH"

helm upgrade --install keda keda --repo https://kedacore.github.io/charts --version "$KEDA_VERSION" \
  -n keda --create-namespace --wait --timeout 5m >/dev/null

pkill -f 'port-forward svc/ksmc-controller 18081' || true
(kubectl -n "$NAMESPACE" port-forward svc/ksmc-controller 18081:8080 >/dev/null 2>&1 &)
for _ in $(seq 30); do curl -sf $API/healthz >/dev/null && break; sleep 1; done
ksmc login $API -u admin -p "${KSMC_PASSWORD:?}" --name keda >/dev/null
TOKEN=$(ksmc token create e2e-keda --days 1)
kubectl -n "$NAMESPACE" create secret generic e2e-keda-token --from-literal=token="$TOKEN" --dry-run=client -o yaml | kubectl apply -f - >/dev/null

kubectl apply -f - >/dev/null <<YAML
apiVersion: ksmc.io/v1alpha1
kind: ServiceTask
metadata: {name: e2ek-lobby, namespace: $NAMESPACE}
spec:
  environment: server
  software: {name: paper, version: latest}
  memoryMb: 512
  minServiceCount: 1
  maxServiceCount: 3
---
apiVersion: keda.sh/v1alpha1
kind: TriggerAuthentication
metadata: {name: e2e-keda-ksmc, namespace: $NAMESPACE}
spec:
  secretTargetRef:
    - {parameter: token, name: e2e-keda-token, key: token}
---
apiVersion: keda.sh/v1alpha1
kind: ScaledObject
metadata: {name: e2ek-lobby, namespace: $NAMESPACE}
spec:
  scaleTargetRef: {apiVersion: ksmc.io/v1alpha1, kind: ServiceTask, name: e2ek-lobby}
  minReplicaCount: 2
  maxReplicaCount: 3
  pollingInterval: 10
  triggers:
    - type: metrics-api
      authenticationRef: {name: e2e-keda-ksmc}
      metadata:
        url: http://ksmc-controller.$NAMESPACE.svc:8080/api/v1/tasks/e2ek-lobby
        valueLocation: status.onlinePlayers
        targetValue: "20"
        authMode: bearer
YAML

ok=false
for _ in $(seq 60); do
  ready=$(kubectl -n "$NAMESPACE" get scaledobject e2ek-lobby -o jsonpath='{.status.conditions[?(@.type=="Ready")].status}' 2>/dev/null || true)
  min=$(kubectl -n "$NAMESPACE" get mctask e2ek-lobby -o jsonpath='{.spec.minServiceCount}')
  count=$(kubectl -n "$NAMESPACE" get mcsvc -l ksmc.io/task=e2ek-lobby -o name | wc -l)
  if [[ "$ready" == True && "$min" == 2 && "$count" -ge 2 ]]; then ok=true; break; fi
  sleep 5
done
if [[ "$ok" != true ]]; then
  echo "KEDA : ScaledObject Ready=$ready, minServiceCount=$min, services=$count (attendu True, 2, 2)" >&2
  kubectl -n "$NAMESPACE" describe scaledobject e2ek-lobby | tail -20 >&2
  kubectl -n "$NAMESPACE" get hpa -o wide >&2 || true
  exit 1
fi
echo "KEDA : la task e2ek-lobby a 2 services, demandés par le ScaledObject"

kubectl -n "$NAMESPACE" delete scaledobject e2ek-lobby --wait >/dev/null
kubectl -n "$NAMESPACE" delete mctask/e2ek-lobby triggerauthentication/e2e-keda-ksmc secret/e2e-keda-token --ignore-not-found >/dev/null
ksmc token list 2>/dev/null | awk '/e2e-keda/ {print $1}' | xargs -r -n1 ksmc token revoke >/dev/null 2>&1 || true
pkill -f 'port-forward svc/ksmc-controller 18081' || true
