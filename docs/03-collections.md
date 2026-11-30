# 1주차-3. 컬렉션 설계와 MongoDB 선택

## 컬렉션

### events (타임라인, 이벤트 한 건 = 문서 한 개)

`event_id, doc_no, item_id, type, qty, balance_after, journal_id, occurred_at, received_at`

| 인덱스 | 키 | 목적 |
|---|---|---|
| `uq_event_id` | `event_id` (유니크) | 멱등. 같은 이벤트의 두 번째 삽입이 `DuplicateKeyError` 로 막힌다 |
| `ix_item_time` | `item_id` ↑, `occurred_at` ↓, `event_id` ↓ | 품목 타임라인. 같음 조건(품목) 뒤에 정렬 키를 둬서 정렬을 인덱스로 끝낸다 |
| `ix_time` | `occurred_at` ↓, `event_id` ↓ | 전체 타임라인과 기간·유형 필터 |

`_id` 를 `event_id` 로 쓰지 않고 따로 유니크 인덱스를 둔 이유: 인덱스를 빼 보는 시험(망가뜨리기 1)을 할 수 있어야 해서다. 운영에서는 `_id` 로 써도 된다.

### item_summary (품목별 요약, `_id` = item_id)

`received_qty, shipped_qty, moves, balance_after, last_occurred_at, last_event_id, updated_at`

이벤트 한 건을 집계 파이프라인 갱신(update pipeline) 한 번으로 반영한다. 합계는 덧셈이라 순서와 무관하고, `balance_after` 는 `(last_occurred_at, last_event_id)` 보다 큰 이벤트일 때만 바꾼다. 이벤트 삽입과 같은 트랜잭션이다.

### dead_letters

형식이 틀린 메시지의 원문(4000자까지), 사유, 파티션, 오프셋.

## 반영 흐름

```
Kafka 메시지 ─ 검증(pydantic) ─ 실패 → dead_letters
                    │성공
         트랜잭션 시작
           events.insert_one            ← event_id 중복이면 DuplicateKeyError → 건너뜀(이미 처리)
           item_summary.update_one(upsert, 집계 파이프라인)
         커밋
   (배치 전체 반영 뒤) Kafka 오프셋 커밋
```

## 왜 MongoDB 인가, 아닌가 (PostgreSQL 대안 비교)

| 관점 | MongoDB | PostgreSQL |
|---|---|---|
| 데이터 모양 | 이벤트 한 건이 문서 하나. 필드가 늘어도(이벤트 스키마 진화) 컬렉션을 바꾸지 않는다 | 고정 컬럼이면 `ALTER TABLE`, 자유 필드는 `jsonb` |
| 이 서비스의 질의 | 단일 컬렉션 조회뿐 | 마찬가지로 조인 없음. 복합 인덱스 하나로 같은 일을 한다 |
| 원자성 | 단일 문서 갱신은 기본, 문서 두 개(이벤트+요약)는 트랜잭션이 필요하고 레플리카 셋이어야 한다 | 트랜잭션이 기본 |
| 멱등 | 유니크 인덱스 + `DuplicateKeyError` | `INSERT … ON CONFLICT DO NOTHING` |
| 요약 갱신 | 집계 파이프라인 갱신(조건부 최신값) | `INSERT … ON CONFLICT DO UPDATE` + `CASE`/`GREATEST` |
| 수평 확장 | `item_id` 해시 샤딩이 자연스럽다(시도하지 않음) | 파티셔닝/Citus 같은 추가 구성 |

결론: 이 서비스의 질의와 일관성 요구만 놓고 보면 PostgreSQL 로도 같은 설계가 되고, 규모가 작으면 더 단순하다. MongoDB 를 고른 이유는 (1) 이벤트 형식이 바뀌어도 읽기 모델 스키마를 건드리지 않는 문서 모델을 직접 써 보려는 것, (2) 요약 갱신을 집계 파이프라인 한 번으로 표현하는 방식을 익히려는 것이다. PostgreSQL 쪽 구현과의 성능 비교는 하지 않았다.
