#!/usr/bin/env bash
# 장애 주입 1: 부하 중에 DB 컨테이너를 멈췄다가 살린다. 알림이 울리고 해소되는 시각을 기록한다.
cd "$(dirname "$0")/../.."
OUT=results/observability-2/alert_db_down.log; : > "$OUT"; : > logs/alerts.log
python3 obs/scripts/load.py --seconds 150 --threads 4 --rate 20 --out results/observability-2/alert_db_down_load.json > /dev/null &
LP=$!
sleep 20; echo "$(date +%T) DB 중단" | tee -a "$OUT"; docker stop erp-obs-db > /dev/null
sleep 70; echo "$(date +%T) DB 재기동" | tee -a "$OUT"; docker start erp-obs-db > /dev/null
wait $LP
sleep 45
echo "--- 웹훅 수신" | tee -a "$OUT"; cat logs/alerts.log | tee -a "$OUT"
