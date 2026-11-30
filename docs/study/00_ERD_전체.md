작성 2026-11-30. 근거는 GitLab happyzerojun/mini-erp의 엔티티 클래스와 각 브랜치 코드다. 테이블 정의는 코드에서 직접 읽었고, 코드에 없는 FK는 "논리 관계"로 표시했다.

## 먼저 짚을 점: FK가 거의 없다

코드의 JPA 엔티티를 보면 진짜 `@ManyToOne` 외래키는 `journal_line.entry_id`, `journal_line.account_id` 둘뿐이다. `stock.item_id`, `stock_ledger.item_id`, `journal_entry.period_ym`, `journal_entry.reverses_id`는 컬럼만 있고 DB 외래키 제약이 없다. 면접에서 ERD를 그릴 때 실선(물리 FK)과 점선(논리 관계)을 구분해서 말해야 한다. "왜 FK를 안 걸었나"를 물으면, 쓰기량이 많은 수불·감사 테이블에 FK 검사 비용을 더하지 않았고 정합성은 서비스 계층과 정합성 점검 API(`IntegrityService`)로 확인했다고 답한다. 단 이건 코드에서 이유를 적어 둔 곳을 찾지 못한 해석이다. 본인 설계 의도와 다르면 본인 말로 고쳐서 쓴다.

## 1. 모놀리스 핵심 9개 테이블 (main, 전 브랜치 공통)

```mermaid
erDiagram
  item ||--|| stock : "item_id 유니크(논리)"
  item ||--o{ stock_ledger : "item_id(논리)"
  account ||--o{ journal_line : "account_id FK"
  journal_entry ||--|{ journal_line : "entry_id FK"
  journal_entry |o--o| journal_entry : "reverses_id 유니크(논리, 역분개)"
  accounting_period ||--o{ journal_entry : "ym = period_ym(논리)"
  item {
    bigint id PK
    varchar30 code UK
    varchar100 name
    bigint standard_cost
  }
  stock {
    bigint id PK
    bigint item_id UK
    bigint qty "CHECK qty >= 0"
    bigint version "낙관적 락"
  }
  stock_ledger {
    bigint id PK
    bigint item_id "IX(item_id, id)"
    bigint change_qty
    bigint balance_after
    varchar10 ref_type
    varchar50 ref_no
    date move_date
    timestamp created_at
    varchar50 created_by
  }
  account {
    bigint id PK
    varchar10 code UK
    varchar50 name
    varchar10 type "ASSET LIABILITY EQUITY REVENUE EXPENSE"
  }
  accounting_period {
    bigint id PK
    varchar7 ym UK
    varchar6 status "OPEN CLOSED"
    timestamp closed_at
    varchar closed_by
  }
  journal_entry {
    bigint id PK
    date entry_date
    varchar7 period_ym "IX(period_ym, entry_date)"
    varchar20 source_type
    varchar50 source_no "IX"
    bigint reverses_id UK
    timestamp created_at
    varchar50 created_by
  }
  journal_line {
    bigint id PK
    bigint entry_id FK
    bigint account_id FK
    bigint debit
    bigint credit "CHECK 한쪽만 양수"
  }
  audit_log {
    bigint id PK
    varchar50 actor
    varchar30 action
    varchar30 entity_type
    varchar50 entity_id
    varchar500 before_value
    varchar500 after_value
    timestamp created_at
  }
```

읽는 법
- `stock_ledger`, `journal_entry`, `journal_line`, `audit_log`는 `AppendOnlyListener`가 붙은 INSERT 전용이다. `@PreUpdate`, `@PreRemove`에서 예외를 던진다.
- `journal_line`의 CHECK는 `debit >= 0 AND credit >= 0 AND (debit = 0 OR credit = 0) AND (debit + credit) > 0`이다. 한 줄에 차변과 대변이 같이 있거나 0원인 줄을 DB가 거부한다. 서비스를 우회한 SQL도 막힌다(AccountingTest).
- 전표 한 건의 차변합 = 대변합은 CHECK로 못 건다. 여러 행에 걸친 규칙이라서다. `JournalService.post`가 저장 전에 검증한다.
- 정정은 UPDATE가 아니라 `reverses_id`가 원전표를 가리키는 역분개 전표를 열린 달에 올린다. `reverses_id`가 UNIQUE라 한 전표를 두 번 되돌릴 수 없다.
- `accounting_period`에 행이 없는 달은 열린 달로 취급한다(`PeriodService` 주석에 한계로 적혀 있다).
- `stock.version`은 `@Version`이다. 낙관적 락 전략에서만 충돌 감지에 쓰이고, 조건부 UPDATE와 비관적 락에서는 쓰지 않는다.

## 2. 이벤트·읽기 모델 (feat/kafka-events)

```mermaid
erDiagram
  outbox_event {
    bigint id PK
    varchar40 event_id UK
    varchar30 event_type
    varchar50 aggregate_key "메시지 키 = itemId"
    varchar2000 payload
    timestamp created_at
    timestamp published_at "IX(published_at, id), NULL이면 미발행"
    int attempts
  }
  processed_event {
    varchar40 event_id PK "중복 소비 방지"
    timestamp processed_at
    bigint latency_ms
  }
  item_movement_summary {
    bigint item_id PK
    bigint received_qty
    bigint shipped_qty
    bigint event_count
    bigint last_balance
    timestamp updated_at
  }
```

- `outbox_event`는 업무 테이블과 같은 DB에 있고 입출고와 한 트랜잭션으로 INSERT된다. 롤백되면 같이 사라진다.
- `processed_event.event_id`가 PK라서 같은 이벤트가 두 번 와도 두 번째 INSERT가 PK 충돌로 실패한다. 이게 멱등 소비의 실체다.
- `item_movement_summary`는 이벤트로 만든 읽기 모델(CQRS의 읽기 쪽)이다. 검증식은 `received_qty - shipped_qty = 현재고`.

## 3. 월 마감 배치 (feat/batch-ci)

```mermaid
erDiagram
  stock_snapshot {
    bigint id PK
    varchar7 ym "UK(ym, item_id)"
    bigint item_id
    bigint closing_qty
    timestamp created_at
  }
  close_run_lock {
    varchar7 ym PK "동시 마감 방지"
    timestamp started_at
  }
```

- Spring Batch가 만드는 `BATCH_JOB_INSTANCE`, `BATCH_JOB_EXECUTION`, `BATCH_STEP_EXECUTION` 등 메타테이블이 따로 있다. 재시작 지점이 여기 저장된다.
- `(ym, item_id)` UNIQUE가 UPSERT 멱등성의 근거다.
- `close_run_lock`의 PK 충돌이 "이미 마감 중"의 판정이다. 만료는 30분이고 하트비트는 없다(한계).

## 4. 인증 (feat/security)

```mermaid
erDiagram
  app_user ||--o{ refresh_token : "user_id(논리)"
  app_user {
    bigint id PK
    varchar50 username UK
    varchar100 password_hash "BCrypt"
    varchar20 role "ADMIN CLERK"
    boolean enabled
  }
  refresh_token {
    bigint id PK
    varchar36 family_id "IX, 같은 로그인에서 나온 토큰 묶음"
    bigint user_id
    varchar64 token_hash "SHA-256, 원문 저장 안 함"
    varchar10 status "ACTIVE ROTATED REVOKED"
    timestamp expires_at
    timestamp created_at
  }
```

## 5. MSA 분리 후 (feat/msa): DB가 둘로 갈라진다

```mermaid
erDiagram
  item ||--|| stock : "item_id"
  item ||--o{ stock_ledger : "item_id"
  item {
    bigint id PK
    varchar40 code UK
    bigint standard_cost
  }
  stock {
    bigint item_id PK
    bigint qty
  }
  stock_ledger {
    bigint id PK
    bigint item_id "IX(item_id, id)"
    bigint qty_change
    bigint balance_after
    varchar20 reason "RECEIPT SHIPMENT COMPENSATION"
    varchar60 doc_no
    timestamp created_at
  }
```

위가 재고 서비스 DB(inventory)이고 outbox_event, processed_event를 각자 하나씩 더 갖는다(outbox_event는 event_type 대신 topic 컬럼).

```mermaid
erDiagram
  journal_entry ||--|{ journal_line : "entry_id"
  journal_entry {
    bigint id PK
    varchar60 doc_no UK "멱등 키: 재고 doc_no와 같은 값"
    date entry_date
    varchar20 type
    timestamp created_at
  }
  journal_line {
    bigint id PK
    bigint entry_id "IX"
    varchar10 account_code "account 테이블 없이 코드 문자열"
    bigint debit
    bigint credit
  }
  accounting_period {
    varchar7 ym PK
    boolean closed
  }
```

위가 회계 서비스 DB(accounting)다. 모놀리스와 달라진 점: 계정과목 테이블이 사라지고 `account_code` 문자열이 됐다(서비스 사이 조인 불가), 전표 멱등 키가 `doc_no` UNIQUE가 됐다(이벤트가 3번 와도 전표 1건), 기간은 `closed` 불리언 하나다. 서비스를 나누면 FK와 조인을 포기한다는 말을 이 ERD로 설명할 수 있다.

## 6. 고가용성 실험용 (feat/ha, 별도 스키마)

```mermaid
erDiagram
  items ||--o{ orders : "item_id FK"
  items {
    bigint id PK
    text name
    int price
    int stock "CHECK stock >= 0"
  }
  orders {
    uuid id PK "클라이언트가 만든 UUID"
    bigint item_id FK
    int qty
    timestamptz created_at
  }
```

HA 실험은 장애 전환 시간을 재는 게 목적이라 스키마를 일부러 작게 했다. 주문 ID를 UUID로 둔 덕에 "201을 받은 주문이 새 주 DB에 있는가"를 건수로 대조할 수 있었다(6회 모두 일치).

## 면접에서 이 ERD를 그리는 순서

1. item, stock, stock_ledger를 그리고 "현재고는 이력의 합과 같아야 한다"를 말한다.
2. journal_entry, journal_line, account를 그리고 "차변합 = 대변합"과 CHECK를 말한다.
3. accounting_period를 그리고 "마감하면 입고·출고·전표·역분개가 423"을 말한다.
4. audit_log와 INSERT 전용을 말한다.
5. 질문이 이어지면 outbox_event, processed_event(이벤트), refresh_token(인증) 순으로 확장한다.

<details>
<summary>회상 질문 5개 (답을 접어 둠)</summary>

1. (개념) 이 ERD에서 진짜 DB 외래키는 몇 개이고 어디인가?
   <details><summary>답</summary>journal_line.entry_id, journal_line.account_id 두 개. 나머지는 컬럼으로만 이어진 논리 관계다.</details>
2. (왜) 정정을 UPDATE가 아니라 역분개 전표로 하는 이유는?
   <details><summary>답</summary>전표는 감사 대상이라 원본이 남아야 하고, 마감한 달의 숫자가 사후에 바뀌면 결산이 어긋난다. 원전표는 그대로 두고 차대를 뒤집은 새 전표를 열린 달에 올린다.</details>
3. (트레이드오프) FK를 안 건 대신 무엇으로 정합성을 확인하나, 그 방식의 약점은?
   <details><summary>답</summary>IntegrityService 점검 API(현재고 = 수불 합, 전표 차대 일치)와 테스트. 약점은 점검을 돌려야 발견한다는 점이고, 잘못된 item_id가 들어가는 것 자체는 DB가 막지 않는다.</details>
4. (장애 상황) 메시지가 두 번 소비되면 어느 테이블의 어떤 제약이 막나?
   <details><summary>답</summary>processed_event.event_id PK. 두 번째 INSERT가 충돌하고, 반영과 같은 트랜잭션이라 반영도 롤백된다. MSA의 회계 쪽은 journal_entry.doc_no UNIQUE.</details>
5. (내 프로젝트 적용) 새 도메인에 INSERT 전용 테이블을 두려면 JPA 계층과 DB 중 어디서 막고, 각각의 구멍은?
   <details><summary>답</summary>JPA 리스너는 SQL 직접 실행을 못 막는다. DB 트리거(Oracle용을 만들었다)는 우회가 어렵지만 DB마다 문법이 다르고 이 프로젝트는 PostgreSQL용을 만들지 않았다. 둘을 같이 두는 게 안전하다.</details>
</details>

> 💡 아이디어: 이 ERD를 Crowfoot(ERD 서비스)에 올려 요구사항과 연결하면, 발표 때 "요구사항 → 테이블 근거" 표를 바로 보여 줄 수 있다.
