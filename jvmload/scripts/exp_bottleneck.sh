#!/usr/bin/env bash
# 병목 실험: 품목당 수불 2만 건이 쌓인 상태에서 변형 3개를 번갈아 3회씩 같은 부하(RATE TPS)로 잰다. JFR 은 끈다.
#   base: 수불 목록 전체 반환 + 수불 합계를 매번 다시 계산(예전 동작)
#   v1  : 수불 목록 100건 페이징
#   v2  : v1 + 재고 조회의 수불 합계를 최근 잔고 읽기로 대체
cd "$(dirname "$0")/.."/..
RATE="${1:-1000}"
for rep in 1 2 3; do
  for v in base v1 v2; do
    case $v in
      base) E="ERP_PERF_LEDGER_LIST_LIMIT=0,ERP_PERF_LEDGER_SUM_MODE=full";;
      v1)   E="ERP_PERF_LEDGER_LIST_LIMIT=100,ERP_PERF_LEDGER_SUM_MODE=full";;
      v2)   E="ERP_PERF_LEDGER_LIST_LIMIT=100,ERP_PERF_LEDGER_SUM_MODE=last";;
    esac
    python3 jvmload/scripts/profile.py bn_${v}_r${RATE}_$rep $RATE jar=toggle appenv=$E ids=$PWD/jvmload/results/ids.json jfr=0 duration=60 warmup=20 | head -1
  done
done
