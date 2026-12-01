# RB-1 가용성 알림 (ErrorBudgetBurnPage / ErrorBudgetBurnWarn / TargetDown)

대상: 시험 환경(`incident/docker-compose.yml`). AI와 함께 작성했다.

## 1. 확인 (목표 1분)
1. 번 레이트 확인: `sli:client_error_ratio:rate1m` 이 0.144 를 넘으면 페이지 수준(버짓의 14.4배 소모).
2. api 가 스크레이프되는가: `up{job="api"}`. 0 이면 RB-1-B(프로세스) 로 간다.

## 2. 로그 요약 (목표 1분)
```bash
docker compose logs api --no-log-prefix --since 60s | jq -r 'select(.status>=500) | .error' | sort | uniq -c | sort -rn
```
- `PoolTimeout` 또는 연결 오류: DB 경로 → 3-A
- 오류 없이 지연만: RB-2
- `dep_ms` 가 0 이 아니고 오류: 가격 서비스 경로 → 3-B

## 3. trace_id 로 좁히기
```bash
TID=$(docker compose logs api --no-log-prefix --since 30s | jq -r 'select(.status>=500) | .trace_id' | head -1)
docker compose logs --no-log-prefix --since 2m | jq -c "select(.trace_id==\"$TID\")"
```
- api 로그만 있고 pricing 로그가 없다: 요청이 가격 서비스에 도달하지 못했다(DB 에서 실패했거나 가격 서비스 연결 실패).
- api 의 `db_ms` 가 0 이고 오류가 PoolTimeout: DB 연결을 못 얻었다 → 3-A.
- api 의 `dep_ms` 가 있고 pricing 로그가 없다: 가격 서비스 연결 실패 → 3-B.

### 3-0 PoolTimeout 의 의미를 가른다 (DB 연결 실패 vs DB 지연)
`PoolTimeout` 은 DB 에 닿지 못해서도, DB 가 느려 연결이 모두 점유돼서도 난다. 로그의 `db_ms` 는 둘 다 0 이다. api 컨테이너에서 DB 경로를 직접 시험한다.
```bash
docker compose exec -T api python -c "import time,psycopg;t=time.time();c=psycopg.connect('postgresql://erp:erp@toxiproxy:5433/erp',connect_timeout=15);c.execute('select 1').fetchone();print(round((time.time()-t)*1000),'ms')"
```
- 1초 안에 오류(연결 거부): DB 연결 실패 → 3-A
- 성공하지만 500ms 초과: DB 응답 지연 → RB-2 4절의 DB 지연 항목(토큰 한 번 왕복이 느리면 연결 수립에 수 초가 걸린다)
### 3-A DB 연결 실패
- 확인: `docker compose ps postgres`, `docker compose exec postgres pg_isready -U erp`, 프록시 상태 `curl -s localhost:8474/proxies/pg`
- 조치(시험 환경): 프록시 복구. 운영에서는 DB 담당에게 에스컬레이션.
### 3-B 가격 서비스 연결 실패
- 확인: `curl -s localhost:8474/proxies/pricing`
- 조치: 프록시 복구. 개선 후에는 대체 응답이 켜져 있어 사용자 영향이 없다(RB-2 참고).

## 4. 복구 확인
`sli:client_error_ratio:rate15s` 가 0 이고 `ErrorBudgetBurnPage` 가 resolved 로 바뀐다. 10초 연속 성공률 99% 이상.

## RB-1-B 프로세스가 죽은 경우 (TargetDown)
`docker compose ps api`, `docker inspect -f '{{.State.OOMKilled}} {{.RestartCount}}' incident-api-1`. OOMKilled 가 true 면 RB-3. 아니면 `docker compose up -d api`.
