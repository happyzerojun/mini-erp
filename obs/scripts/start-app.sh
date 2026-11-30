#!/usr/bin/env bash
# 앱을 호스트에서 띄운다. JWT 키와 admin 비밀번호는 매번 무작위로 만들어 obs/.env.local 에 둔다(커밋 안 함).
set -euo pipefail
cd "$(dirname "$0")/../.."
ENVF=obs/.env.local
if [ ! -f "$ENVF" ]; then
  printf 'ERP_JWT_SECRET=%s\nERP_ADMIN_PASSWORD=%s\n' "$(openssl rand -hex 32)" "$(openssl rand -hex 12)" > "$ENVF"
fi
set -a; . "$ENVF"; set +a
mkdir -p logs
export SPRING_PROFILES_ACTIVE=postgres DB_URL=jdbc:postgresql://localhost:15442/erp DB_USER=erp DB_PASSWORD=erp
export DB_POOL="${DB_POOL:-20}" DDL_AUTO=update
export SPRING_DATASOURCE_HIKARI_CONNECTION_TIMEOUT="${HIKARI_TIMEOUT:-3000}"   # 풀이 막히면 30초 기다리지 않고 3초 만에 실패시킨다
exec java -Xms512m -Xmx1g -jar target/mini-erp-0.1.0.jar
