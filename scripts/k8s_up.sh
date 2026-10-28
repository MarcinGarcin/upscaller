#!/usr/bin/env bash
# Sets up a local Kubernetes cluster (kind), installs prerequisites (NGINX Ingress, KEDA),
# builds and loads container images, and deploys the Upscaller microservices stack.
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
CLUSTER_NAME="${KIND_CLUSTER_NAME:-upscaller}"

command -v kind >/dev/null || { echo "kind is required: https://kind.sigs.k8s.io/" >&2; exit 1; }
command -v kubectl >/dev/null || { echo "kubectl is required: https://kubernetes.io/docs/tasks/tools/" >&2; exit 1; }
command -v docker >/dev/null || { echo "docker is required" >&2; exit 1; }

echo "== [1/6] Checking kind cluster '$CLUSTER_NAME'..."
if ! kind get clusters | grep -q "^${CLUSTER_NAME}$"; then
  echo "Creating kind cluster with ingress-ready node configuration..."
  cat <<EOF | kind create cluster --name "$CLUSTER_NAME" --config=-
kind: Cluster
apiVersion: kind.x-k8s.io/v1alpha4
nodes:
- role: control-plane
  kubeadmConfigPatches:
  - |
    kind: InitConfiguration
    nodeRegistration:
      kubeletExtraArgs:
        node-labels: "ingress-ready=true"
  extraPortMappings:
  - containerPort: 80
    hostPort: 80
    protocol: TCP
  - containerPort: 443
    hostPort: 443
    protocol: TCP
EOF
else
  echo "kind cluster '$CLUSTER_NAME' already exists."
fi

kubectl cluster-info --context "kind-${CLUSTER_NAME}"

echo "== [2/6] Installing NGINX Ingress Controller..."
kubectl apply -f https://raw.githubusercontent.com/kubernetes/ingress-nginx/main/deploy/static/provider/kind/deploy.yaml
echo "Waiting for Ingress Controller to become ready..."
kubectl wait --namespace ingress-nginx \
  --for=condition=ready pod \
  --selector=app.kubernetes.io/component=controller \
  --timeout=180s || true

echo "== [3/6] Installing KEDA (Kubernetes Event-driven Autoscaling)..."
kubectl apply --server-side -f https://github.com/kedacore/keda/releases/download/v2.13.0/keda-2.13.0.yaml
echo "Waiting for KEDA operator to become ready..."
kubectl wait --namespace keda \
  --for=condition=ready pod \
  --selector=app=keda-operator \
  --timeout=180s || true

echo "== [4/6] Building local container images..."
docker build -t upscaller-model-init:latest -f "$ROOT_DIR/scripts/model_export/Dockerfile" "$ROOT_DIR"
docker build -t upscaller-auth-service:latest "$ROOT_DIR/auth-service"
docker build -t upscaller-task-service:latest "$ROOT_DIR/task-service"
docker build -t upscaller-inference-worker:latest "$ROOT_DIR/inference-worker"
docker build -t upscaller-api-gateway:latest "$ROOT_DIR/api-gateway"
docker build -t upscaller-client:latest "$ROOT_DIR/client"

echo "== [5/6] Loading images into kind cluster '$CLUSTER_NAME'..."
kind load docker-image upscaller-model-init:latest --name "$CLUSTER_NAME"
kind load docker-image upscaller-auth-service:latest --name "$CLUSTER_NAME"
kind load docker-image upscaller-task-service:latest --name "$CLUSTER_NAME"
kind load docker-image upscaller-inference-worker:latest --name "$CLUSTER_NAME"
kind load docker-image upscaller-api-gateway:latest --name "$CLUSTER_NAME"
kind load docker-image upscaller-client:latest --name "$CLUSTER_NAME"

echo "== [6/6] Applying Kubernetes manifests..."
kubectl apply -k "$ROOT_DIR/deploy/k8s/overlays/local"

echo "Waiting for core services rollout..."
kubectl -n upscaller rollout status statefulset/postgres --timeout=120s
kubectl -n upscaller rollout status deployment/rabbitmq --timeout=120s
kubectl -n upscaller rollout status statefulset/minio --timeout=120s
kubectl -n upscaller wait --for=condition=complete job/model-init --timeout=300s || true
kubectl -n upscaller rollout status deployment/auth-service --timeout=120s
kubectl -n upscaller rollout status deployment/task-service --timeout=120s
kubectl -n upscaller rollout status deployment/api-gateway --timeout=120s
kubectl -n upscaller rollout status deployment/client --timeout=120s
kubectl -n upscaller rollout status deployment/worker-fast --timeout=120s
kubectl -n upscaller rollout status deployment/worker-standard --timeout=120s

echo ""
echo "=== Upscaller Kubernetes cluster successfully deployed! ==="
echo "Client UI: http://localhost/"
echo "API Gateway: http://localhost/api/"
echo "Run smoke test: scripts/e2e_smoke.sh"
