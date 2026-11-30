# 1주차-3. DAG 설계

`daily_item_mart` (`@daily`, `max_active_runs=1`, 생성 시 일시정지, 기본 재시도 2회·간격 10초, 태스크 실패·재시도 콜백, SLA 콜백).

```
extract ──► validate_source ──► transform_load ──► dq_checks
```

| 태스크 | 하는 일 | 실패 시 |
|---|---|---|
| extract | 그날 수불·전표를 CSV 로 내려받는다(`ledger_<ds>.csv`). 같은 날짜는 같은 파일 이름이라 다시 돌리면 덮어쓴다 | 일시 오류는 재시도 |
| validate_source | 도착 제어 행 존재, 받은 행 수 = 상류가 알린 행 수, 0건 아님, 필수 값 누락·수량 0·알 수 없는 유형·ID 중복, 음수 재고(`balance_after < 0`), 전표 차대 일치 | `AirflowFailException`(재시도하지 않는다. 다시 해도 같은 결과라서) |
| transform_load | 한 트랜잭션: 스테이징 날짜 삭제 후 적재 → 마트 날짜 삭제 → 품목 4묶음으로 집계·삽입 → 전표 집계 → 적재 기록 → 커밋. 예외면 전부 롤백 | 재시도(멱등이라 안전) |
| dq_checks | 적재 뒤 대조: 행 수(마트 합 = 원천 = 추출), 품목·날짜 중복 없음, 마트 마감 수량 = 원천 수불 누적 합, 음수 재고 없음, 전표 차대 일치. 결과를 `dq_result` 에 기록 | `AirflowFailException` |

## 멱등성

적재는 "그 날짜를 지우고 넣기"를 하나의 트랜잭션에 넣는다. 도중에 실패하면 롤백되어 이전 상태가 그대로이고, 성공하면 항상 같은 결과다. 날짜가 키라서 다른 날짜는 건드리지 않는다.

## 알림

실습 환경에는 메일·메신저가 없어 `pipeline_alert` 에 기록한다. 종류: `task_retry`, `task_failed`, `sla_miss`. 운영이라면 콜백에서 외부로 보낸다.

## 실험용 스위치(Airflow Variable)

`load_mode`(idempotent | naive), `inject_fault`(none | load_midway), `skip_validate`(true | false). 기본값은 정상 동작이다.
