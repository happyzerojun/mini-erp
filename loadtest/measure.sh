#!/bin/sh
# 맥/리눅스용 측정 스크립트(measure.ps1 이식). 사용: loadtest/measure.sh NAME SCENARIO VUS DURATION STRATEGY
# k6 는 docker 로 실행하고, 부하 중간(60% 지점)에 kubectl top 과 Prometheus 값을 기록한다.
NAME=$1; SCEN=${2:-mixed}; VUS=${3:-30}; DUR=${4:-60s}; STRAT=${5:-CONDITIONAL}
ROOT=$(cd "$(dirname "$0")/.." && pwd); OUT=$ROOT/results/mac/raw; mkdir -p "$OUT"
PROM=http://127.0.0.1:19090/api/v1/query
SEC=${DUR%s}
q() { curl -s --get "$PROM" --data-urlencode "query=$2" > "$OUT/$NAME.prom.$1.json"; }
docker run --rm -v "$ROOT/loadtest:/s" -v "$OUT:/r" grafana/k6:0.55.0 run \
  -e SCENARIO=$SCEN -e VUS=$VUS -e DURATION=$DUR -e STRATEGY=$STRAT \
  --summary-export=/r/$NAME.json /s/erp.js > "$OUT/$NAME.k6.txt" 2>&1 &
PID=$!
sleep $(( SEC * 6 / 10 > 15 ? SEC * 6 / 10 : 15 ))
date -u +%FT%TZ > "$OUT/$NAME.snap.txt"
kubectl -n erp top pods --no-headers >> "$OUT/$NAME.snap.txt" 2>&1
q hikari_active 'max_over_time(hikaricp_connections_active[30s])'
q hikari_pending 'max_over_time(hikaricp_connections_pending[30s])'
q hikari_acquire_ms 'rate(hikaricp_connections_acquire_seconds_sum[30s]) / rate(hikaricp_connections_acquire_seconds_count[30s]) * 1000'
q app_cpu 'max_over_time(process_cpu_usage[30s])'
q http_p95_s 'histogram_quantile(0.95, sum by (le,pod)(rate(http_server_requests_seconds_bucket{uri!~"/actuator.*"}[30s])))'
q http_rps 'sum by (pod)(rate(http_server_requests_seconds_count{uri!~"/actuator.*"}[30s]))'
wait $PID
echo "$NAME done"; grep -E 'http_reqs|http_req_duration\.|http_req_failed|unexpected_status' "$OUT/$NAME.k6.txt"
