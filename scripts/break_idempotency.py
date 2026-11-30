#!/usr/bin/env python3
"""망가뜨리기 1: 적재 중간에 태스크가 실패한 뒤 다시 실행하면 중복 적재되는가.
멱등 모드(날짜 delete+insert, 한 트랜잭션)와 비멱등 모드(append, 묶음마다 커밋)를 같은 장애로 비교한다.
장애: transform_load 가 마트 적재 4묶음 중 2묶음 뒤에 예외(Variable inject_fault=load_midway). 재시도 2회 후 실패 → 장애 제거 → 전체 다시 실행."""
from lib import alerts, clear, dq, dump, psql, reset_mart, setvar, snapshot_mart, trigger, wait_run

DAG = "daily_item_mart"
DATES = {"idempotent": "2026-10-14", "naive": "2026-10-15"}   # 같은 논리 날짜로는 DAG 실행을 두 번 만들 수 없어 모드마다 날짜를 나눈다
DS = DATES["idempotent"]
out = {"dates": DATES, "expected": {d: {"ledger_rows": int(psql("erp_src", f"SELECT count(*) FROM stock_ledger WHERE move_date='{d}'")[0][0]),
                                       "mart_item_rows": int(psql("erp_src", f"SELECT count(DISTINCT item_id) FROM stock_ledger WHERE move_date='{d}'")[0][0])} for d in DATES.values()}}
for mode, table in (("idempotent", "mart_daily_item"), ("naive", "mart_daily_item_naive")):
    DS = DATES[mode]
    reset_mart(); setvar("load_mode", mode); setvar("inject_fault", "load_midway"); setvar("skip_validate", "false")
    rid = f"b1_{mode}_{DS}"   # run_id 는 날짜까지 넣어 이전 실행과 겹치지 않게 한다
    r1 = trigger(DAG, DS, rid)
    after_fail = {"run": r1, **snapshot_mart(DS, table), "alerts": [a["kind"] for a in alerts(DS)]}
    setvar("inject_fault", "none")
    clear(DAG, DS)
    r2 = wait_run(DAG, rid)
    final = {"run": r2, **snapshot_mart(DS, table), "dq": dq(DS), "audit_rows": int(psql("erp_mart", f"SELECT count(*) FROM load_audit WHERE ds='{DS}'")[0][0])}
    out[mode] = {"after_failure": after_fail, "after_clean_rerun": final}
setvar("load_mode", "idempotent"); setvar("inject_fault", "none")
dump("results/break1_rerun_after_failure.json", out)
