#!/usr/bin/env bash
# Stockage principal S3 (storage.s3) : un controller déjà installé passe à un bucket (SeaweedFS dans le cluster), ses templates
# y sont envoyés et quittent le volume. Prérequis : Ksmc installé (release ksmc) dans $NAMESPACE, $KSMC_PASSWORD, CLI construite.
set -euo pipefail
cd "$(dirname "$0")/.."
NAMESPACE=${NAMESPACE:-ksmc}
SEAWEEDFS=4.58
KEY=e2e-access SECRET=e2e-secret-key-0123456789
export PATH="$PWD/ksmc-cli/build/install/ksmc/bin:$PATH"
s3() { curl -sf --aws-sigv4 "aws:amz:us-east-1:s3" --user "$KEY:$SECRET" "$@"; }

kubectl -n "$NAMESPACE" apply -f - >/dev/null <<YAML
apiVersion: v1
kind: Secret
metadata: {name: e2e-s3}
stringData:
  access-key: $KEY
  secret-key: $SECRET
  s3.json: '{"identities":[{"name":"ksmc","credentials":[{"accessKey":"$KEY","secretKey":"$SECRET"}],"actions":["Admin","Read","Write","List","Tagging"]}]}'
---
apiVersion: apps/v1
kind: Deployment
metadata: {name: e2e-s3}
spec:
  selector: {matchLabels: {app: e2e-s3}}
  template:
    metadata: {labels: {app: e2e-s3}}
    spec:
      containers:
        - name: seaweedfs
          image: chrislusf/seaweedfs:$SEAWEEDFS
          args: [server, -dir=/data, -s3, -s3.port=8333, -s3.config=/etc/s3/s3.json]
          ports: [{containerPort: 8333}]
          volumeMounts: [{name: config, mountPath: /etc/s3}, {name: data, mountPath: /data}]
          readinessProbe: {tcpSocket: {port: 8333}, periodSeconds: 3}
      volumes:
        - {name: config, secret: {secretName: e2e-s3, items: [{key: s3.json, path: s3.json}]}}
        - {name: data, emptyDir: {}}
---
apiVersion: v1
kind: Service
metadata: {name: e2e-s3}
spec:
  selector: {app: e2e-s3}
  ports: [{port: 8333}]
YAML
kubectl -n "$NAMESPACE" rollout status deploy/e2e-s3 --timeout=180s >/dev/null
(kubectl -n "$NAMESPACE" port-forward svc/e2e-s3 18333:8333 >/dev/null 2>&1 &)
for _ in $(seq 30); do s3 -X PUT http://localhost:18333/ksmc >/dev/null 2>&1 && break; sleep 2; done
s3 "http://localhost:18333/ksmc?list-type=2" >/dev/null

API=http://localhost:18083
(kubectl -n "$NAMESPACE" port-forward svc/ksmc-controller 18083:8080 >/dev/null 2>&1 &)
for _ in $(seq 30); do curl -sf $API/healthz >/dev/null && break; sleep 1; done
ksmc login $API -u admin -p "${KSMC_PASSWORD:?}" --name s3 >/dev/null
echo 'motd=avant S3' | ksmc template put e2e-s3/lobby server.properties >/dev/null
pkill -f 'port-forward svc/ksmc-controller 18083' || true

helm upgrade ksmc deploy/helm/ksmc -n "$NAMESPACE" --reuse-values --set storage.s3.bucket=ksmc \
  --set storage.s3.endpoint="http://e2e-s3.$NAMESPACE.svc:8333" --set storage.s3.existingSecret=e2e-s3 --wait --timeout 5m >/dev/null
kubectl -n "$NAMESPACE" rollout status deploy/ksmc-controller --timeout=180s >/dev/null
# le controller attend le bail de leadership de l'ancien Pod avant d'ouvrir le stockage
# (logs lus d'abord : avec pipefail, `logs | grep -q` échoue quand grep ferme le tube avant la fin)
s3_used() { grep -q "Stockage principal : S3" <<<"$(kubectl -n "$NAMESPACE" logs deploy/ksmc-controller 2>/dev/null)"; }
for _ in $(seq 60); do s3_used && break; sleep 3; done
s3_used || { echo "le controller n'utilise pas S3" >&2; exit 1; }
s3 "http://localhost:18333/ksmc?list-type=2&prefix=templates/e2e-s3/" | grep -q "templates/e2e-s3/lobby/server.properties" \
  || { echo "template absent du bucket" >&2; exit 1; }
if kubectl -n "$NAMESPACE" exec deploy/ksmc-controller -- test -d /data/templates; then echo "templates encore sur le volume" >&2; exit 1; fi

(kubectl -n "$NAMESPACE" port-forward svc/ksmc-controller 18083:8080 >/dev/null 2>&1 &)
for _ in $(seq 30); do curl -sf $API/healthz >/dev/null && break; sleep 1; done
ksmc login $API -u admin -p "$KSMC_PASSWORD" --name s3 >/dev/null
ksmc template cat e2e-s3/lobby server.properties | grep -qx 'motd=avant S3'
echo 'motd=sur S3' | ksmc template put e2e-s3/lobby server.properties >/dev/null
s3 "http://localhost:18333/ksmc/templates/e2e-s3/lobby/server.properties" | grep -qx 'motd=sur S3'
echo "Stockage S3 : templates déplacés du volume vers le bucket, lus et écrits par l'API"
pkill -f 'port-forward svc/ksmc-controller 18083' || true
pkill -f 'port-forward svc/e2e-s3 18333' || true
