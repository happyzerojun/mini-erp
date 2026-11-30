#!/usr/bin/env bash
# 튜닝 스윕: 개선된 코드(v2)에서 HikariCP 풀 크기와 톰캣 스레드 수를 바꿔 같은 부하(RATE TPS, 포화점 근처)로 2회씩 잰다.
cd "$(dirname "$0")/.."/..
RATE="${1:-2500}"
for rep in 1 2; do
  for cfg in "pool10 10 200" "pool20 20 200" "pool40 40 200" "pool80 80 200" "pool160 160 200" "thr100 40 100" "thr400 40 400"; do
    set -- $cfg
    python3 jvmload/scripts/profile.py tn_$1_r${RATE}_$rep $RATE jar=toggle appenv=ERP_PERF_LEDGER_LIST_LIMIT=100,ERP_PERF_LEDGER_SUM_MODE=last DB_POOL=$2 TOMCAT_THREADS=$3 ids=$PWD/jvmload/results/ids.json jfr=0 duration=40 warmup=15 | head -1 | cut -c1-20
  done
done
