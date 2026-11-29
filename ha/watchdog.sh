#!/bin/bash
# primary 를 1초(INTERVAL)마다 확인하고, THRESHOLD 번 연속 실패하면 복제본을 승격한다.
# 펜싱(옛 primary 격리)과 옛 primary 재합류는 구현하지 않았다.
INTERVAL=${INTERVAL:-1}
THRESHOLD=${THRESHOLD:-3}
LOG=/results/watchdog.log
export PGPASSWORD=${PGPASSWORD:-postgres}
fail=0
log() { echo "$(date +%s.%N) $*" | tee -a "$LOG"; }
log "start interval=$INTERVAL threshold=$THRESHOLD"
while true; do
  if pg_isready -h pg1 -p 5432 -t 1 -q; then
    [ "$fail" -gt 0 ] && log "primary 회복 fail=$fail"
    fail=0
  else
    fail=$((fail+1)); log "primary 응답 없음 fail=$fail"
    if [ "$fail" -ge "$THRESHOLD" ]; then
      log "승격 시작"
      psql -h pg2 -U postgres -tAc "select pg_promote(true, 60)" 2>&1 | tee -a "$LOG"
      log "승격 완료"
      sleep infinity
    fi
  fi
  sleep "$INTERVAL"
done
