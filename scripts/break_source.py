#!/usr/bin/env python3
"""망가뜨리기 2: 원천 데이터가 늦거나 빠지거나 이상할 때 품질 검사가 어떻게 동작하는가.
사례: (a) 도착 안 함  (b) 부분 도착(40% 누락, 상류는 20000건이라고 알림)  (c) 음수 재고 1건.
각 사례를 ① 검증 켠 상태 ② 검증을 끈 상태(실험용 스위치) ③ 원천 복구 후 재실행 순서로 돌리고 마트 상태를 원천에서 직접 계산한 값과 대조한다."""
import time

from lib import alerts, clear, dq, dump, psql, reset_mart, setvar, snapshot_mart, trigger, wait_run

DAG = "daily_item_mart"


def expected(ds: str) -> dict:
    r = psql("erp_src", f"""SELECT count(*), coalesce(sum(moves),0), md5(coalesce(string_agg(item_id||':'||rc||':'||sh||':'||moves||':'||closing, ',' ORDER BY item_id, rc, closing), ''))
        FROM (SELECT item_id, sum(CASE WHEN change_qty>0 THEN change_qty ELSE 0 END) rc, sum(CASE WHEN change_qty<0 THEN -change_qty ELSE 0 END) sh,
                     count(*) moves, (array_agg(balance_after ORDER BY id DESC))[1] closing FROM stock_ledger WHERE move_date='{ds}' GROUP BY item_id) t""")[0]
    return {"mart_rows": int(r[0]), "sum_moves": int(r[1]), "md5": r[2]}


def hold(ds, cond="true"):
    psql("erp_src", "CREATE TABLE IF NOT EXISTS hold_ledger (LIKE stock_ledger); CREATE TABLE IF NOT EXISTS hold_journal (LIKE journal_entry_line); CREATE TABLE IF NOT EXISTS hold_control (LIKE source_control)")
    psql("erp_src", f"INSERT INTO hold_ledger SELECT * FROM stock_ledger WHERE move_date='{ds}' AND {cond}; DELETE FROM stock_ledger WHERE move_date='{ds}' AND {cond}")


def restore(ds):
    psql("erp_src", f"INSERT INTO stock_ledger SELECT * FROM hold_ledger; TRUNCATE hold_ledger; INSERT INTO journal_entry_line SELECT * FROM hold_journal; TRUNCATE hold_journal; INSERT INTO source_control SELECT * FROM hold_control; TRUNCATE hold_control")


def missing(ds):
    hold(ds)
    psql("erp_src", f"INSERT INTO hold_journal SELECT * FROM journal_entry_line WHERE entry_date='{ds}'; DELETE FROM journal_entry_line WHERE entry_date='{ds}'; INSERT INTO hold_control SELECT * FROM source_control WHERE move_date='{ds}'; DELETE FROM source_control WHERE move_date='{ds}'")


def partial(ds):
    hold(ds, "id % 5 IN (0, 1)")


def negative(ds):
    row = psql("erp_src", f"SELECT id, balance_after FROM stock_ledger WHERE move_date='{ds}' ORDER BY id DESC LIMIT 1")[0]
    psql("erp_src", f"CREATE TABLE IF NOT EXISTS hold_neg (id bigint, balance_after bigint); TRUNCATE hold_neg; INSERT INTO hold_neg VALUES ({row[0]}, {row[1]}); UPDATE stock_ledger SET balance_after = -5 WHERE id = {row[0]}")


def restore_negative(ds):
    psql("erp_src", "UPDATE stock_ledger s SET balance_after = h.balance_after FROM hold_neg h WHERE s.id = h.id")


CASES = [("missing", "2026-10-20", missing, restore), ("partial", "2026-10-21", partial, restore), ("negative_stock", "2026-10-22", negative, restore_negative)]
out = {}
for name, ds, brk, rest in CASES:
    reset_mart(); setvar("load_mode", "idempotent"); setvar("inject_fault", "none"); setvar("skip_validate", "false")
    exp = expected(ds)
    brk(ds)
    rid = f"b2_{name}"
    t0 = time.time()
    r1 = trigger(DAG, ds, rid)
    c1 = {"state": r1["state"], "tasks": r1["tasks"], "seconds_to_terminal_state": round(time.time() - t0, 1), "mart": snapshot_mart(ds),
          "dq": [x for x in dq(ds) if not x["passed"]], "alerts": [(a["kind"], a["task"], a["try"]) for a in alerts(ds)]}
    setvar("skip_validate", "true")
    clear(DAG, ds)
    r2 = wait_run(DAG, rid)
    c2 = {"state": r2["state"], "tasks": r2["tasks"], "mart": snapshot_mart(ds), "dq_failed": [x for x in dq(ds) if not x["passed"]]}
    rest(ds)
    setvar("skip_validate", "false")
    clear(DAG, ds)
    r3 = wait_run(DAG, rid)
    s3 = snapshot_mart(ds)
    c3 = {"state": r3["state"], "mart": s3, "matches_source_expected": (s3["mart_rows"], s3["sum_moves"], s3["md5"]) == (exp["mart_rows"], exp["sum_moves"], exp["md5"])}
    out[name] = {"date": ds, "expected_from_source": exp, "1_validation_on": c1, "2_validation_off": c2, "3_after_source_restored": c3}
setvar("skip_validate", "false")
dump("results/break2_source_problems.json", out)
