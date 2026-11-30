#!/usr/bin/env bash
# 망가뜨리기: 느린 요청(커넥션을 오래 쥠)이 전체 지연에 미치는 영향. 개선 코드(v2), 품목당 수불 2만 건. JFR 은 끈다.
#  break2_*: 느린 쿼리 5%(500ms) @1500 TPS  ← 느린 쿼리 하나로 전체 지연
#  break1_*: 느린 쿼리 2%(4000ms) @1000 TPS ← 커넥션 풀 고갈(동시 점유 80 > 풀 40)
cd "$(dirname "$0")/.."/..
APP="ERP_PERF_LEDGER_LIST_LIMIT=100,ERP_PERF_LEDGER_SUM_MODE=last,ERP_LOADTEST_ENABLED=true"
K="K6_SCRIPT=jvmload/k6/erp_break.js"
run() { # label rate pool extra_app extra_k6
  python3 jvmload/scripts/profile.py "$1" "$2" jar=toggle "appenv=$APP$4" DB_POOL=$3 ids=$PWD/jvmload/results/ids.json jfr=0 duration=45 warmup=15 "k6=$K$5" | head -1 | cut -c1-20
}
for rep in 1 2; do
  run break2_control_$rep 1500 40 "" ",SLOW_FRAC=0"
  run break2_slow5pct_500ms_$rep 1500 40 "" ",SLOW_FRAC=0.05,SLOW_MS=500"
  run break2_slow5pct_500ms_pool100_$rep 1500 100 "" ",SLOW_FRAC=0.05,SLOW_MS=500"
  run break2_slow5pct_20ms_fixed_$rep 1500 40 "" ",SLOW_FRAC=0.05,SLOW_MS=20"
  run break1_exhaust_timeout30s_$rep 1000 40 "" ",SLOW_FRAC=0.02,SLOW_MS=4000"
  run break1_exhaust_timeout2s_$rep 1000 40 ",SPRING_DATASOURCE_HIKARI_CONNECTION_TIMEOUT=2000" ",SLOW_FRAC=0.02,SLOW_MS=4000"
done
