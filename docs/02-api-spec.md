# 1주차-2. API 스펙

기본 주소 `http://localhost:18500`(개발), 컨테이너는 8000. 오류는 FastAPI 기본 형식(`{"detail": ...}`). 자동 문서는 `/docs`.

| 메서드 경로 | 설명 |
|---|---|
| GET `/health` | MongoDB ping 과 소비자 상태. `{"status":"UP","consumer":"running"}` |
| GET `/stats` | 소비 통계: consumed, applied, duplicates, invalid, retries |
| GET `/items/{item_id}/summary` | 품목 요약. 이력이 없으면 404 |
| GET `/items/{item_id}/events` | 품목 타임라인(최신순) |
| GET `/events` | 전체 타임라인(최신순) |

## 타임라인 쿼리 파라미터

| 이름 | 설명 |
|---|---|
| `limit` | 1 이상. 기본 50, 최대 200(넘기면 200으로 줄인다). 0 이하는 422 |
| `cursor` | 이전 응답의 `next_cursor`. 형식이 틀리면 400 |
| `type` | `STOCK_RECEIVED` 또는 `STOCK_SHIPPED`. 그 외는 422 |
| `occurred_from`, `occurred_to` | ISO 8601. 이상(from) ~ 미만(to) |

응답: `{"items":[{event_id, doc_no, item_id, type, qty, balance_after, journal_id, occurred_at}], "next_cursor": "…"|null}`

## keyset 페이징

정렬은 `(occurred_at desc, event_id desc)`. 커서는 마지막 항목의 `(occurred_at 밀리초, event_id)` 를 base64 로 감싼 값이고, 다음 페이지는 "그 키보다 작은 것"이다. `event_id` 가 보조 키라서 시각이 같은 이벤트가 많아도 건너뛰거나 겹치지 않는다(같은 시각 100개씩 묶인 500건을 37개씩 14페이지로 넘겨 누락·중복 0 확인, 통합 테스트). OFFSET 페이징과 달리 뒤 페이지로 가도 비용이 일정하지만, 임의 페이지로 점프할 수는 없다.

## 요약 응답

```json
{"item_id":3,"received_qty":702,"shipped_qty":265,"net_qty":437,"moves":113,"balance_after":204,"last_occurred_at":"2026-11-01T00:08:07Z"}
```
