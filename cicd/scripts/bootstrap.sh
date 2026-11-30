#!/usr/bin/env bash
# 레지스트리 + kind 클러스터 + Gitea/Jenkins 를 올린다. 비밀값은 cicd/.env.local 에 무작위로 만든다(커밋 안 함).
set -euo pipefail
cd "$(dirname "$0")/.."
[ -f .env.local ] || printf 'JENKINS_ADMIN_PASSWORD=%s\nGITEA_PASSWORD=%s\nBUILD_TOKEN=%s\nWEBHOOK_PASSWORD=%s\n' "$(openssl rand -hex 10)" "$(openssl rand -hex 10)" "$(openssl rand -hex 10)" "$(openssl rand -hex 10)" > .env.local
set -a; . ./.env.local; set +a
# 1) 로컬 레지스트리
docker inspect kind-registry >/dev/null 2>&1 || docker run -d --restart=always -p 127.0.0.1:15050:5000 --name kind-registry registry:2 >/dev/null
# 2) kind
kind get clusters | grep -q '^erp-cicd$' || kind create cluster --config kind-config.yaml
docker network connect kind kind-registry 2>/dev/null || true
for n in $(kind get nodes --name erp-cicd); do
  docker exec "$n" mkdir -p /etc/containerd/certs.d/kind-registry:5000
  printf '[host."http://kind-registry:5000"]\n' | docker exec -i "$n" tee /etc/containerd/certs.d/kind-registry:5000/hosts.toml >/dev/null
done
# 3) Gitea, Jenkins
docker compose up -d --build
docker network connect kind erp-gitea 2>/dev/null || true
echo "bootstrap 완료"
