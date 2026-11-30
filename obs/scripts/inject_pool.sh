#!/usr/bin/env bash
# 장애 주입 2: 풀 5개, 느린 쿼리(기간 인덱스 제거) 20스레드. 대기 커넥션이 쌓이는 것과 ErpHikariPending 알림을 본다.
cd "$(dirname "$0")/../.."
OUT=results/observability-2/alert_pool.log; : > "$OUT"; : > logs/alerts.log
Q() { docker exec -i erp-obs-db psql -U erp -d erp -c "$1" > /dev/null; }
pkill -f mini-erp-0.1.0.jar; sleep 2
Q "DROP INDEX IF EXISTS ix_ledger_move_date;"
DB_POOL=5 HIKARI_TIMEOUT=20000 nohup obs/scripts/start-app.sh > logs/stdout.log 2>&1 &
sleep 24; curl -s localhost:18480/actuator/health > /dev/null
echo "$(date +%T) 부하 시작(20스레드, 풀 5, 인덱스 없음)" | tee -a "$OUT"
python3 obs/scripts/load.py --seconds 100 --threads 20 --mix "get:/api/reports/ledger-summary?from=2025-03-01&to=2025-03-31" --out results/observability-2/alert_pool_load.json > /dev/null
echo "$(date +%T) 부하 종료" | tee -a "$OUT"
sleep 50
echo "--- 웹훅 수신" | tee -a "$OUT"; cat logs/alerts.log | tee -a "$OUT"
echo "--- 부하 결과" | tee -a "$OUT"; cat results/observability-2/alert_pool_load.json | tee -a "$OUT"
Q "CREATE INDEX IF NOT EXISTS ix_ledger_move_date ON stock_ledger (move_date) INCLUDE (item_id, change_qty);"
