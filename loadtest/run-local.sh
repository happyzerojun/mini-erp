#!/usr/bin/env bash
# 로컬 Docker에서 PostgreSQL 16 + 앱 jar + k6를 한 번에 돌리고 정리한다. 사용: loadtest/run-local.sh mixed|hot [VUS] [DURATION]
# 앱은 eclipse-temurin:21-jre 컨테이너(CPU 2, 메모리 1GB), DB는 postgres:16(CPU 2, 메모리 1GB)로 제한한다.
set -euo pipefail
SCENARIO=${1:-mixed}; VUS=${2:-30}; DURATION=${3:-60s}
cd "$(dirname "$0")/.."
NET=erp-load-net
mkdir -p results
cleanup() { docker rm -f erp-load-app erp-load-db >/dev/null 2>&1 || true; docker network rm $NET >/dev/null 2>&1 || true; }
trap cleanup EXIT
cleanup
docker network create $NET >/dev/null
docker run -d --name erp-load-db --network $NET --cpus 2 --memory 1g \
  -e POSTGRES_DB=erp -e POSTGRES_USER=erp -e POSTGRES_PASSWORD=erp postgres:16 >/dev/null
until docker exec erp-load-db pg_isready -U erp -d erp >/dev/null 2>&1; do sleep 1; done
docker run -d --name erp-load-app --network $NET --cpus 2 --memory 1g -p 127.0.0.1:18480:18480 \
  -v "$PWD/target/mini-erp-0.1.0.jar:/app.jar:ro" \
  -e SPRING_PROFILES_ACTIVE=postgres -e DB_URL=jdbc:postgresql://erp-load-db:5432/erp -e DB_USER=erp -e DB_PASSWORD=erp -e DDL_AUTO=update \
  eclipse-temurin:21-jre java -Xmx512m -jar /app.jar >/dev/null
until curl -fs http://127.0.0.1:18480/actuator/health/readiness >/dev/null 2>&1; do sleep 2; done
docker run --rm --network $NET -v "$PWD/loadtest:/s:ro" -v "$PWD/results:/r" grafana/k6:0.55.0 run \
  -e BASE=http://erp-load-app:18480 -e SCENARIO=$SCENARIO -e VUS=$VUS -e DURATION=$DURATION \
  ${K6_EXTRA:-} --summary-export=/r/k6-$SCENARIO.json /s/erp.js | tee results/k6-$SCENARIO.txt
