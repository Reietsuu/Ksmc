#!/usr/bin/env bash
# Snapshots CSI d'un service statique (spec.backup.volumeSnapshots) avec le pilote csi-driver-host-path : prise pendant que le
# serveur tourne (écritures suspendues), puis restauration. Prérequis : Ksmc installé dans $NAMESPACE, mot de passe admin
# $KSMC_PASSWORD, CLI construite (installDist).
set -euo pipefail
cd "$(dirname "$0")/.."
NAMESPACE=${NAMESPACE:-ksmc}
SNAPSHOTTER=v8.7.1
HOSTPATH=v1.19.0
WORK=$(mktemp -d)
export PATH="$PWD/ksmc-cli/build/install/ksmc/bin:$PATH"
RAW=https://raw.githubusercontent.com/kubernetes-csi/external-snapshotter/$SNAPSHOTTER

for crd in volumesnapshotclasses volumesnapshotcontents volumesnapshots; do
  kubectl apply -f "$RAW/client/config/crd/snapshot.storage.k8s.io_$crd.yaml" >/dev/null
done
kubectl apply -f "$RAW/deploy/kubernetes/snapshot-controller/rbac-snapshot-controller.yaml" >/dev/null
kubectl apply -f "$RAW/deploy/kubernetes/snapshot-controller/setup-snapshot-controller.yaml" >/dev/null
git clone -q --depth 1 --branch "$HOSTPATH" https://github.com/kubernetes-csi/csi-driver-host-path "$WORK/hostpath"
"$WORK/hostpath/deploy/kubernetes-latest/deploy.sh" >/dev/null
kubectl apply -f "$WORK/hostpath/examples/csi-storageclass.yaml" -f "$WORK/hostpath/examples/csi-volumesnapshotclass.yaml" >/dev/null
kubectl -n kube-system rollout status deploy/snapshot-controller --timeout=180s >/dev/null

API=http://localhost:18082
(kubectl -n "$NAMESPACE" port-forward svc/ksmc-controller 18082:8080 >/dev/null 2>&1 &)
for _ in $(seq 30); do curl -sf $API/healthz >/dev/null && break; sleep 1; done
ksmc login $API -u admin -p "${KSMC_PASSWORD:?}" --name snapshots >/dev/null

phase() { kubectl -n "$NAMESPACE" get mcsvc e2es-survie-1 -o jsonpath='{.status.phase}' 2>/dev/null; }
wait_for() { local what=$1 tries=$2; shift 2; for _ in $(seq "$tries"); do "$@" && return 0; sleep 5; done; echo "délai dépassé : $what" >&2; return 1; }
running() { [[ "$(phase)" == Running ]]; }
pod() { kubectl -n "$NAMESPACE" get mcsvc e2es-survie-1 -o jsonpath='{.status.podName}'; }
marker() { kubectl -n "$NAMESPACE" exec "$(pod)" -c server -- cat /server/marqueur.txt; }

kubectl apply -f - >/dev/null <<YAML
apiVersion: ksmc.io/v1
kind: ServiceTask
metadata: {name: e2es-survie, namespace: $NAMESPACE}
spec:
  environment: server
  software: {name: paper, version: latest}
  memoryMb: 1024
  minServiceCount: 1
  maxServiceCount: 1
  static: true
  storage: {size: 1Gi, storageClassName: csi-hostpath-sc}
  backup:
    schedule: "0 3 * * *"
    archives: false
    volumeSnapshots: {className: csi-hostpath-snapclass}
YAML
wait_for "serveur démarré" 180 running
kubectl -n "$NAMESPACE" exec "$(pod)" -c server -- sh -c 'echo avant > /server/marqueur.txt'

ksmc service snapshot create e2es-survie-1 >/dev/null
ready() { kubectl -n "$NAMESPACE" get volumesnapshot -l ksmc.io/service=e2es-survie-1 -o jsonpath='{.items[0].status.readyToUse}' 2>/dev/null | grep -qx true; }
wait_for "snapshot prêt" 60 ready
SNAP=$(kubectl -n "$NAMESPACE" get volumesnapshot -l ksmc.io/service=e2es-survie-1 -o jsonpath='{.items[0].metadata.name}')
# l'événement suit la reprise des écritures, quelques instants après que le snapshot est prêt
events() { kubectl -n "$NAMESPACE" get events --field-selector involvedObject.name=e2es-survie-1 -o jsonpath='{range .items[*]}{.reason} {.message}{"\n"}{end}'; }
taken() { grep -q "VolumeSnapshotTaken $SNAP$" <<<"$(events)"; }
for _ in $(seq 30); do taken && break; sleep 2; done
taken || { echo "snapshot pris sans suspension des écritures : $(events)" >&2; exit 1; }
ksmc service snapshot list e2es-survie-1 | grep -q "$SNAP"

kubectl -n "$NAMESPACE" exec "$(pod)" -c server -- sh -c 'echo apres > /server/marqueur.txt'
ksmc service snapshot restore e2es-survie-1 "$SNAP" >/dev/null
restored() { [[ "$(kubectl -n "$NAMESPACE" get pvc -l ksmc.io/service=e2es-survie-1 -o jsonpath='{.items[0].spec.dataSource.name}')" == "$SNAP" ]] && running; }
wait_for "service restauré et redémarré" 120 restored
[[ "$(marker)" == avant ]] || { echo "marqueur après restauration : $(marker) (attendu : avant)" >&2; exit 1; }
echo "Snapshots CSI : $SNAP pris pendant que le serveur tournait, puis restauré"

kubectl -n "$NAMESPACE" delete mctask e2es-survie --wait --timeout=180s >/dev/null
kubectl -n "$NAMESPACE" delete volumesnapshot -l ksmc.io/service=e2es-survie-1 >/dev/null
rm -rf "$WORK"
pkill -f 'port-forward svc/ksmc-controller 18082' || true
