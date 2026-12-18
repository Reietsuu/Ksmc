#!/usr/bin/env bash
# Controllers actifs en parallèle (docs/HA.md) : un worker et le controller actif se partagent les services, puis l'actif reprend
# tout quand le worker s'arrête. Services arrêtés (desiredState: Stopped) : réconciliés sans démarrer de Pod.
# Prérequis : Ksmc installé dans $NAMESPACE par helm (release ksmc), cluster à un nœud (volume ReadWriteOnce partagé).
set -euo pipefail
cd "$(dirname "$0")/.."
NAMESPACE=${NAMESPACE:-ksmc}
k() { kubectl -n "$NAMESPACE" "$@"; }
fail() { echo "$*" >&2; exit 1; }

helm upgrade ksmc deploy/helm/ksmc -n "$NAMESPACE" --reuse-values --set controller.workers=1 --wait --timeout 5m >/dev/null
k rollout status deploy/ksmc-controller-worker --timeout=180s >/dev/null
for _ in $(seq 30); do [[ $(k get lease -l ksmc.io/member=true -o name | wc -l) -ge 2 ]] && break; sleep 2; done
[[ $(k get lease -l ksmc.io/member=true -o name | wc -l) -ge 2 ]] || fail "deux membres attendus : $(k get lease -l ksmc.io/member=true -o name)"
sleep 12 # période d'observation du nouveau membre

services() { # $1 : préfixe, $2 : nombre
  for i in $(seq 1 "$2"); do printf -- '---\napiVersion: ksmc.io/v1\nkind: CloudService\nmetadata: {name: %s-%s, labels: {e2e: workers}}\nspec: {environment: server, software: {name: paper}, desiredState: Stopped}\n' "$1" "$i"; done
}
stopped() { # tous les services du préfixe sont Stopped
  [[ $(k get mcsvc -l e2e=workers -o jsonpath='{range .items[*]}{.metadata.name} {.status.phase}{"\n"}{end}' | grep "^$1-" | grep -vc " Stopped$") == 0 ]]
}
services e2ew 16 | k apply -f - >/dev/null
for _ in $(seq 60); do stopped e2ew && break; sleep 2; done
stopped e2ew || fail "services non réconciliés : $(k get mcsvc -l e2e=workers)"
# logs lus d'abord (pipefail et grep -q)
worker=$(k logs deploy/ksmc-controller-worker); coordinator=$(k logs deploy/ksmc-controller)
w=$(grep -c "Service e2ew-" <<<"$worker" || true); c=$(grep -c "Service e2ew-" <<<"$coordinator" || true)
[[ $w -gt 0 && $c -gt 0 ]] || fail "répartition attendue entre les deux controllers (worker : $w, actif : $c)"
echo "Workers : 16 services répartis (worker : $w lignes, actif : $c lignes)"

helm upgrade ksmc deploy/helm/ksmc -n "$NAMESPACE" --reuse-values --set controller.workers=0 --wait --timeout 5m >/dev/null
for _ in $(seq 30); do [[ $(k get lease -l ksmc.io/member=true -o name | wc -l) -eq 1 ]] && break; sleep 2; done
services e2ex 8 | k apply -f - >/dev/null
for _ in $(seq 30); do stopped e2ex && break; sleep 2; done
stopped e2ex || fail "le controller actif n'a pas repris la part du worker : $(k get mcsvc -l e2e=workers)"
k delete mcsvc -l e2e=workers --timeout=120s >/dev/null
echo "Workers : le controller actif reprend tout après l'arrêt du worker"
