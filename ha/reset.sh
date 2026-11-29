#!/bin/bash
# 환경을 처음부터 다시 올린다(볼륨 삭제). 사용: reset.sh [동기복제: sync]
cd "$(dirname "$0")"
docker compose --profile failover down -v > /dev/null 2>&1
docker compose --profile failover up -d --build > /dev/null 2>&1
for i in $(seq 1 60); do
  n=$(docker exec erpha-pg1-1 psql -U postgres -tAc "select count(*) from pg_stat_replication where state='streaming'" 2>/dev/null)
  [ "$n" = "1" ] && break; sleep 1
done
if [ "$1" = "sync" ]; then
  docker exec erpha-pg1-1 psql -U postgres -c "alter system set synchronous_standby_names='*'" -c "select pg_reload_conf()" > /dev/null
  sleep 1
fi
docker exec erpha-pg1-1 psql -U postgres -tAc "select client_addr, state, sync_state from pg_stat_replication"
sleep 10
curl -s -o /dev/null -w "nginx 조회 %{http_code}\n" localhost:18090/api/items/1
