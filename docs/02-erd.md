# 1주차-2. ERD (원천 → 스테이징 → 마트)

```mermaid
erDiagram
    item ||--o{ stock_ledger : "item_id"
    item ||--|| stock : "item_id"
    stock_ledger }o--|| source_control : "move_date 별 기대 행 수"
    stock_ledger ||--o{ stg_ledger : "extract (ds 파티션)"
    journal_entry_line ||--o{ stg_journal : "extract (ds 파티션)"
    stg_ledger ||--o{ mart_daily_item : "품목·날짜로 집계"
    stg_journal ||--o{ mart_daily_journal : "계정·날짜로 집계"
    stock_ledger {
        bigserial id PK
        bigint item_id
        bigint change_qty
        bigint balance_after
        text ref_type
        date move_date
    }
    stock { bigint item_id PK
            bigint qty }
    journal_entry_line {
        bigserial id PK
        date entry_date
        text account_code
        bigint debit
        bigint credit
    }
    source_control { date move_date PK
                     bigint expected_rows
                     timestamptz arrived_at }
    stg_ledger { date ds
                 bigint id }
    mart_daily_item {
        date move_date PK
        bigint item_id PK
        bigint received_qty
        bigint shipped_qty
        int moves
        bigint closing_qty
    }
    mart_daily_journal {
        date entry_date PK
        text account_code PK
        bigint debit_total
        bigint credit_total
        int lines
    }
```

## 원천(erp_src)

미니 ERP 의 `stock_ledger`(수불, 수정·삭제 없는 이력), `stock`(현재고), `journal_entry_line`(전표 라인), `item`. 이 프로젝트에서 새로 둔 것은 `source_control` 하나다. 상류 시스템이 "그날 N 행을 보냈다"고 알리는 제어 테이블이며, 도착 확인에 쓴다. 가상 데이터는 `scripts/gen_source.py` 가 만든다(품목 2,000개, 90일, 하루 2만 건, 수불 180만 행, 전표 360만 행). 품목별 잔고를 이어서 계산하므로 음수 재고가 없고 현재고 = 수불 합이다.

## 스테이징과 마트(erp_mart)

| 테이블 | 키 | 적재 방식 |
|---|---|---|
| `stg_ledger`, `stg_journal` | `ds`(논리 날짜) 파티션 | 그 날짜를 지우고 다시 넣는다 |
| `mart_daily_item` | (move_date, item_id) | 그 날짜를 지우고 다시 넣는다. 한 품목·하루 = 한 행 |
| `mart_daily_journal` | (entry_date, account_code) | 같음 |
| `dq_result` | | 검사 결과 이력(날짜, run_id, 검사명, 통과 여부, 상세) |
| `pipeline_alert` | | 재시도·실패·SLA 알림 기록 |
| `load_audit` | | 적재 한 번마다 한 행(재실행이 실제로 일어났는지 확인용) |
| `mart_daily_item_naive` | 없음 | 망가뜨리기 1 에서만 쓰는 비멱등 적재 대상 |

`mart_daily_item.closing_qty` 는 그날 그 품목의 마지막 수불(`id` 가 가장 큰 행)의 `balance_after` 다. 이동이 없던 품목·날짜는 행이 없다(희소 마트).

## 설계 결정

| 결정 | 이유 |
|---|---|
| 날짜가 키인 마트 | 날짜 단위로 지우고 다시 넣을 수 있어 멱등이 단순해진다. |
| 스테이징을 마트와 분리 | 원천에서 가져온 그대로를 보존해 마트 계산을 SQL 로 다시 돌릴 수 있다. |
| 마트의 기본키 (날짜, 품목) | 멱등 적재에서 중복이 생기면 DB 가 막는 마지막 방어선이다. |
| 비멱등 실험용 테이블은 기본키 없음 | 중복이 조용히 쌓이는 상황을 재현하려고. |
