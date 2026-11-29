#!/bin/bash
# 사용: round.sh <이름> <kill 대상> <살아남아 주문을 셀 DB 컨테이너(pg1|pg2)> [지속초] [kill 시점초]
cd "$(dirname "$0")"
NAME=$1; TARGET=$2; SURV=$3
sleep 2
PRE=$(docker exec erpha-$SURV-1 psql -U postgres -d erp -tAc "select count(*) from orders")
./run-failover.sh $NAME $TARGET ${4:-90} ${5:-30} > /dev/null
sleep 4
POST=$(docker exec erpha-$SURV-1 psql -U postgres -d erp -tAc "select count(*) from orders")
RECOV=$(docker exec erpha-$SURV-1 psql -U postgres -tAc "select pg_is_in_recovery()")
cp results/watchdog.log results/$NAME.watchdog.log 2>/dev/null
{
  echo "라운드 $NAME: $TARGET 강제 종료(SIGKILL)"
  echo "종료 전 주문 행 $PRE, 종료 후 $POST (증가 $((POST-PRE))), 생존 DB 복구모드(t=아직 복제본) $RECOV"
  python3 analyze.py results/$NAME.json $(cat results/$NAME.kill)
  echo "--- 감시기 로그(epoch, kill=$(cat results/$NAME.kill))"
  cat results/$NAME.watchdog.log 2>/dev/null
} | tee results/$NAME.analysis.txt
