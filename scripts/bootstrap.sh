#!/usr/bin/env bash
# 비밀값 생성 → 컨테이너 기동 → 원천/마트 스키마 적용. 재실행해도 안전하다.
set -euo pipefail
cd "$(dirname "$0")/.."
ENVF=infra/.env.local
if [ ! -f "$ENVF" ]; then
  printf 'PG_PASSWORD=%s\nAIRFLOW_ADMIN_PASSWORD=%s\nFERNET_KEY=%s\nWEB_SECRET=%s\n' "$(openssl rand -hex 10)" "$(openssl rand -hex 10)" \
    "$(python3 -c 'import base64,os;print(base64.urlsafe_b64encode(os.urandom(32)).decode())')" "$(openssl rand -hex 16)" > "$ENVF"
fi
docker compose --env-file "$ENVF" -f infra/docker-compose.yml up -d
until docker exec erp-airflow-pg pg_isready -U erp -d airflow >/dev/null 2>&1; do sleep 2; done
docker exec -i erp-airflow-pg psql -q -U erp -d erp_src < sql/01_source_schema.sql
docker exec -i erp-airflow-pg psql -q -U erp -d erp_mart < sql/02_mart_schema.sql
echo "bootstrap 완료"
