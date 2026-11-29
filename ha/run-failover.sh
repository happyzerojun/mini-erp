#!/bin/bash
# 사용: run-failover.sh <라운드이름> <kill할 서비스: pg1|app1|redis> [지속 시간 초] [kill 시점 초]
# 전제: docker compose --profile failover up 이 끝난 상태. 라운드마다 환경을 새로 올린다.
set -e
cd "$(dirname "$0")"
NAME=$1; TARGET=$2; DUR=${3:-90}; KILLAT=${4:-30}
: > results/watchdog.log 2>/dev/null || true
docker run --rm --network erpha_default -v $PWD/k6:/s -v $PWD/results:/r grafana/k6:0.55.0 run \
  -e DURATION=${DUR}s -e READ_RATE=${READ_RATE:-150} -e WRITE_RATE=${WRITE_RATE:-20} \
  --out json=/r/$NAME.json /s/load.js > results/$NAME.k6.txt 2>&1 &
K6PID=$!
sleep $KILLAT
KILLEPOCH=$(docker exec erpha-redis-1 date +%s.%N)
docker stop -t 0 erpha-$TARGET-1 > /dev/null
echo "$KILLEPOCH" > results/$NAME.kill
wait $K6PID || true
echo "kill epoch $KILLEPOCH"
