# 운영 점검·롤백 Runbook

> 가상 데이터 학습용 프로젝트의 런북입니다. 아래 절차 중 **명령을 실제로 실행해 확인한 것**은 각 항목에 표시했고, 표시가 없는 것은 문서로만 정리했습니다. Docker Compose는 이 개발 환경에 Docker 데몬이 없어 `docker compose config` 문법 검사까지만 했습니다.

## 1. 기동·중지·상태

```bash
docker compose up -d --build        # DB 헬스체크 통과 후 앱 기동 (미실행)
docker compose ps                   # db, app 모두 healthy 인지 (미실행)
curl -s localhost:18480/actuator/health/readiness     # {"status":"UP"} (jar 직접 실행으로 확인)
docker compose logs -f app          # 앱 로그 (미실행)
docker compose stop app             # 앱만 중지, DB 데이터는 볼륨 erp-data에 유지 (미실행)
```

- 앱 상태: `/actuator/health/liveness`(프로세스), `/actuator/health/readiness`(DB 연결 포함 준비 상태).
- API 문서: `http://localhost:18480/swagger-ui/index.html`
- 사용 포트 18480(앱), 15432(DB, 로컬 바인딩). 공용 서버에서는 기동 전에 `ss -ltnp | grep -E '18480|15432'`로 충돌을 먼저 확인한다.

## 2. 장애 유형별 점검 순서

| 증상 | 먼저 볼 것 | 원인 후보 | 조치 |
|---|---|---|---|
| 모든 API 5xx, readiness DOWN | `docker compose ps`, `logs db` | DB 컨테이너 중지, 커넥션 풀 고갈(풀 40) | DB 복구 후 앱 재시작. 풀 고갈은 `pg_stat_activity`로 대기 쿼리 확인 |
| 출고가 계속 409(재고 부족) | `GET /api/stocks/{id}` 의 `qty`, `ledgerSum` | 실제 재고 부족, 또는 현재고≠수불합 | 3절 정합성 점검 |
| 쓰기가 423 | 해당 월 마감 여부 | 마감된 달에 입력 | 열린 달 날짜로 입력하거나, 정정은 역분개(4절) |
| 쓰기가 422 | 응답 메시지의 차변합·대변합 | 수동 전표 입력 오류 | 금액 수정 후 재요청. 자동 전표(입출고)에서는 나오지 않아야 한다 |
| 낙관적 락 방식에서 409(충돌 포기) | 앱 로그, 요청 동시성 | 한 행에 경합 집중(README 비교표 참고) | 기본값 CONDITIONAL로 전환 |
| 느려짐 | `pg_stat_activity`, 락 대기 | 인기 품목 행 경합, 인덱스 누락 | `explain analyze`로 `stock_ledger(item_id, id)` 인덱스 사용 확인 |

## 3. 정합성 점검 (확인함: H2·PostgreSQL 테스트 `IntegrityTest`)

```bash
curl -s localhost:18480/api/reports/integrity
# {"stockMismatches":[],"unbalancedEntries":[]}  가 정상
```

같은 내용을 SQL로 직접 확인할 때:

```sql
-- 현재고와 수불 합이 다른 품목
select s.item_id, s.qty, coalesce(sum(l.change_qty),0) as ledger_sum
from stock s left join stock_ledger l on l.item_id = s.item_id
group by s.item_id, s.qty
having s.qty <> coalesce(sum(l.change_qty),0);

-- 차변합 ≠ 대변합 전표
select entry_id, sum(debit), sum(credit) from journal_line
group by entry_id having sum(debit) <> sum(credit);
```

불일치가 나오면
1. 즉시 해당 품목의 출고를 막는다(앱 중지 또는 라우팅 차단).
2. `audit_log`에서 `entity_type='STOCK' and entity_id=<품목>` 이력과 `stock_ledger`를 시간순으로 대조해 어긋난 시점을 찾는다.
3. 재고를 SQL로 직접 고치지 않는다. 수불 이력이 기준이므로, 정정 입출고(사유를 남기는 보정 전표)로 맞춘다. 직접 UPDATE가 불가피하면 변경 전후 값과 사유를 별도 기록으로 남긴다.

## 4. 롤백·정정 절차

| 상황 | 방법 | 확인 |
|---|---|---|
| 요청 처리 중 실패 | 자동. 입출고 한 건은 한 트랜잭션이라 재고·수불·전표·감사 로그가 모두 원복된다 | `RollbackTest` |
| 잘못 올린 전표 | 원전표를 고치지 않고 역분개: `POST /api/journal-entries/{id}/reverse` (열린 달 날짜) | `AccountingTest` |
| 마감한 달의 잘못된 전표 | 마감 달에는 쓸 수 없다. 역분개 전표를 **열린 달**에 올린다 | `AccountingTest` |
| 잘못 마감한 달 | 이 프로젝트에는 마감 해제가 없다(의도). 필요하면 DB에서 `accounting_period.status`를 직접 바꾸고 `audit_log` 수기 기록을 남기는 절차가 필요하며, 승인자 분리는 구현하지 않았다 | 미구현 |
| 앱 배포 롤백 | 이전 이미지 태그로 재기동: `docker compose up -d app` 전에 `image:` 태그를 직전 버전으로 고정 (스키마는 `ddl-auto=update`라 컬럼 추가만 되고 삭제는 안 되므로 직전 버전과 호환) | 미실행 |

## 5. 백업·복구 (미실행, 절차만)

```bash
# 백업
docker compose exec -T db pg_dump -U erp -Fc erp > backup_$(date +%Y%m%d_%H%M).dump
# 복구: 새 DB에 복원해 정합성 점검(3절)을 통과한 뒤 교체
docker compose exec -T db createdb -U erp erp_restore
docker compose exec -T db pg_restore -U erp -d erp_restore < backup_YYYYMMDD_HHMM.dump
```

복구 리허설은 아직 하지 않았다. 리허설 후 소요 시간과 정합성 점검 결과를 이 문서에 추가해야 한다.

## 7. Kafka 이벤트 점검 (`ERP_KAFKA_ENABLED=true`일 때)

```bash
curl -s localhost:18480/api/events/status      # {"outboxPending":0,"outboxTotal":N,"processed":N} 가 정상
curl -s localhost:18480/actuator/prometheus | grep -E 'erp_outbox|erp_event'
```

| 증상 | 확인 | 조치 |
|---|---|---|
| `outboxPending`이 계속 늘어남 | 로그의 `outbox send 실패`·`ack 실패`, 브로커 상태 | 브로커가 복구되면 릴레이가 쌓인 것부터 순서대로 보낸다. 업무 처리는 막히지 않는다. |
| `outboxPending`은 0인데 `processed`가 모자람 | 소비자 로그, DLT 토픽(`erp.stock.events.DLT`) | DLT 메시지의 사유를 확인하고 원인을 고친 뒤 수동으로 다시 넣는다. 재처리 도구는 없다. |
| 같은 이벤트가 여러 번 보임 | `erp_event_duplicates_total` | 정상 동작이다(at-least-once). 소비자가 `processed_event`로 걸러낸 횟수다. |
| 소비 지연이 커짐 | `erp_event_e2e_seconds` 분위수 | 소비자 스레드를 늘린다(`KAFKA_CONCURRENCY`, 파티션 수 이하). CPU를 같이 쓰면 업무 처리량이 줄 수 있다(results/kafka-experiments.md). |

주의: 릴레이는 1개 인스턴스에서만 돌린다는 가정이다. 여러 개를 띄우면 같은 품목의 순서가 바뀔 수 있다(README 한계).

## 6. 알려진 운영 한계

- 스키마 마이그레이션 도구(Flyway 등)가 없다. 운영에서는 `ddl-auto=update`에 의존하면 안 된다.
- 인증이 없다(`X-Actor` 헤더를 그대로 신뢰).
- 마감 직후 경합과 INSERT 전용의 DB 권한 차단은 README 한계 절 참고.
