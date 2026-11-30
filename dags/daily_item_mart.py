"""일 배치: 원천 수불·전표 → (extract) CSV → (validate) 도착·품질 검증 → (transform+load) 마트 → (dq) 사후 검증.
적재는 날짜 단위 delete+insert 를 한 트랜잭션으로 해서, 같은 날짜를 몇 번 다시 돌려도 결과가 같다(멱등).
Variable: load_mode=idempotent|naive(실험용), inject_fault=none|load_midway, skip_validate=true|false(실험용)."""
import csv
import os
from datetime import datetime, timedelta

from airflow.decorators import dag, task
from airflow.exceptions import AirflowFailException
from airflow.models import Variable
from common import DATA_DIR, check_ds, mart, on_failure, on_retry, on_sla_miss, record_dq, src

LEDGER_COLS = "id,item_id,change_qty,balance_after,ref_type,ref_no,move_date,created_at,created_by"
JOURNAL_COLS = "id,entry_date,entry_no,account_code,debit,credit"
REF_TYPES = {"RECEIPT", "SHIPMENT"}

default_args = {
    "retries": 2, "retry_delay": timedelta(seconds=10),
    "on_failure_callback": on_failure, "on_retry_callback": on_retry,
}


def _copy_out(hook, sql: str, path: str) -> int:
    conn = hook.get_conn()
    try:
        with conn.cursor() as cur, open(path, "w", newline="") as f:
            cur.copy_expert(f"COPY ({sql}) TO STDOUT WITH CSV", f)
        with open(path) as f:
            return sum(1 for _ in f)
    finally:
        conn.close()


@dag(dag_id="daily_item_mart", schedule="@daily", start_date=datetime(2026, 9, 1), catchup=False, max_active_runs=1,
     default_args=default_args, is_paused_upon_creation=True, sla_miss_callback=on_sla_miss,
     tags=["erp", "batch"], doc_md=__doc__)
def daily_item_mart():
    @task
    def extract(ds=None):
        ds = check_ds(ds)
        os.makedirs(DATA_DIR, exist_ok=True)
        lp, jp = f"{DATA_DIR}/ledger_{ds}.csv", f"{DATA_DIR}/journal_{ds}.csv"   # 같은 날짜는 같은 파일 이름이라 다시 돌리면 덮어쓴다
        n = _copy_out(src(), f"SELECT {LEDGER_COLS} FROM stock_ledger WHERE move_date = '{ds}' ORDER BY id", lp)
        m = _copy_out(src(), f"SELECT {JOURNAL_COLS} FROM journal_entry_line WHERE entry_date = '{ds}' ORDER BY id", jp)
        return {"ledger_file": lp, "ledger_rows": n, "journal_file": jp, "journal_rows": m}

    @task(sla=timedelta(minutes=30))
    def validate_source(ex: dict, ds=None, run_id=None):
        ds = check_ds(ds)
        if Variable.get("skip_validate", "false") == "true":
            record_dq(ds, run_id, "validate_skipped", True, "검증을 건너뛰었다(실험용 스위치)")
            return "skipped"
        errors = []
        exp = src().get_first("SELECT expected_rows FROM source_control WHERE move_date = %s", parameters=(ds,))
        if exp is None:
            errors.append(f"도착 제어 행이 없다(원천이 {ds} 를 아직 보내지 않았다)")
        elif ex["ledger_rows"] != exp[0]:
            errors.append(f"행 수 불일치: 받은 {ex['ledger_rows']} / 상류가 알린 {exp[0]}")
        if ex["ledger_rows"] == 0:
            errors.append("수불 0건")
        seen, bad_null, zero_qty, bad_type, neg = set(), 0, 0, 0, 0
        with open(ex["ledger_file"], newline="") as f:
            for r in csv.reader(f):
                if any(v == "" for v in r[:8]):
                    bad_null += 1
                    continue
                zero_qty += int(r[2]) == 0
                bad_type += r[4] not in REF_TYPES
                neg += int(r[3]) < 0           # 수불 후 잔고가 음수 = 음수 재고
                seen.add(r[0])
        if len(seen) + bad_null != ex["ledger_rows"]:
            errors.append("수불 ID 중복")
        for cnt, msg in ((bad_null, "필수 값 누락"), (zero_qty, "변동 수량 0"), (bad_type, "알 수 없는 ref_type"), (neg, "음수 재고(balance_after < 0)")):
            if cnt:
                errors.append(f"{msg} {cnt}건")
        d = c = 0
        with open(ex["journal_file"], newline="") as f:
            for r in csv.reader(f):
                d += int(r[4]); c += int(r[5])
        if d != c:
            errors.append(f"전표 차대 불일치 차변 {d} / 대변 {c}")
        record_dq(ds, run_id, "source_validation", not errors, "; ".join(errors) or f"수불 {ex['ledger_rows']}행, 전표 {ex['journal_rows']}행 정상")
        if errors:
            raise AirflowFailException("원천 검증 실패: " + "; ".join(errors))   # 재시도해도 같은 결과라 재시도하지 않는다
        return "ok"

    @task
    def transform_load(ex: dict, _v, ds=None, run_id=None):
        ds = check_ds(ds)
        mode = Variable.get("load_mode", "idempotent")
        fault = Variable.get("inject_fault", "none")
        target = "mart_daily_item" if mode == "idempotent" else "mart_daily_item_naive"
        conn = mart().get_conn()
        conn.autocommit = False
        try:
            cur = conn.cursor()
            for tmp, stg, cols, file_ in (("tmp_l", "stg_ledger", LEDGER_COLS, ex["ledger_file"]), ("tmp_j", "stg_journal", JOURNAL_COLS, ex["journal_file"])):
                cur.execute(f"CREATE TEMP TABLE {tmp} (LIKE {stg} INCLUDING DEFAULTS) ON COMMIT DROP")
                cur.execute(f"ALTER TABLE {tmp} DROP COLUMN ds")
                with open(file_) as f:
                    cur.copy_expert(f"COPY {tmp} ({cols}) FROM STDIN WITH CSV", f)
                if mode == "idempotent":
                    cur.execute(f"DELETE FROM {stg} WHERE ds = %s", (ds,))
                cur.execute(f"INSERT INTO {stg} (ds, {cols}) SELECT %s::date, {cols} FROM {tmp}", (ds,))
            agg = """SELECT move_date, item_id,
                            sum(CASE WHEN change_qty > 0 THEN change_qty ELSE 0 END), sum(CASE WHEN change_qty < 0 THEN -change_qty ELSE 0 END),
                            count(*), (array_agg(balance_after ORDER BY id DESC))[1]
                     FROM stg_ledger WHERE ds = %s AND item_id %% 4 = {b} GROUP BY move_date, item_id"""
            if mode == "idempotent":
                cur.execute("DELETE FROM mart_daily_item WHERE move_date = %s", (ds,))
                cur.execute("DELETE FROM mart_daily_journal WHERE entry_date = %s", (ds,))
            for b in range(4):   # 품목을 4묶음으로 나눠 적재한다. 멱등 모드에서는 모두 한 트랜잭션이다
                cur.execute(f"INSERT INTO {target} (move_date, item_id, received_qty, shipped_qty, moves, closing_qty) " + agg.format(b=b), (ds,))
                if mode == "naive":
                    conn.commit()    # 실험용: 묶음마다 커밋해서 중간 실패 시 일부만 남게 한다
                if fault == "load_midway" and b == 1:
                    raise RuntimeError("장애 주입: 마트 적재 도중 실패(묶음 2/4 이후)")
            cur.execute("""INSERT INTO mart_daily_journal (entry_date, account_code, debit_total, credit_total, lines)
                           SELECT entry_date, account_code, sum(debit), sum(credit), count(*) FROM stg_journal WHERE ds = %s GROUP BY 1, 2""", (ds,))
            cur.execute(f"SELECT count(*) FROM {target} WHERE move_date = %s", (ds,))
            mart_rows = cur.fetchone()[0]
            cur.execute("SELECT count(*) FROM stg_ledger WHERE ds = %s", (ds,))
            led_rows = cur.fetchone()[0]
            cur.execute("INSERT INTO load_audit (ds, run_id, mode, ledger_rows, mart_rows) VALUES (%s,%s,%s,%s,%s)", (ds, run_id, mode, led_rows, mart_rows))
            conn.commit()
        except Exception:
            conn.rollback()
            raise
        finally:
            conn.close()
        return {"mode": mode, "target": target, "ledger_rows": led_rows, "mart_rows": mart_rows}

    @task
    def dq_checks(ex: dict, loaded: dict, ds=None, run_id=None):
        ds = check_ds(ds)
        t = loaded["target"]
        m = mart()
        fails = []

        def check(name, ok, detail):
            record_dq(ds, run_id, name, ok, detail)
            if not ok:
                fails.append(f"{name}: {detail}")

        moves = m.get_first(f"SELECT coalesce(sum(moves), 0) FROM {t} WHERE move_date = %s", parameters=(ds,))[0]
        src_rows = src().get_first("SELECT count(*) FROM stock_ledger WHERE move_date = %s", parameters=(ds,))[0]
        check("row_count_reconcile", moves == src_rows == ex["ledger_rows"], f"마트 합계 {moves} / 원천 {src_rows} / 추출 {ex['ledger_rows']}")
        dup = m.get_first(f"SELECT count(*) - count(DISTINCT item_id) FROM {t} WHERE move_date = %s", parameters=(ds,))[0]
        check("no_duplicate_item_day", dup == 0, f"같은 품목·날짜 중복 행 {dup}")
        closing = dict(m.get_records(f"SELECT item_id, max(closing_qty) FROM {t} WHERE move_date = %s GROUP BY item_id", parameters=(ds,)))
        sums = dict(src().get_records("SELECT item_id, sum(change_qty) FROM stock_ledger WHERE move_date <= %s AND item_id = ANY(%s) GROUP BY item_id",
                                      parameters=(ds, list(closing))))
        mismatch = [i for i, q in closing.items() if sums.get(i) != q]
        check("closing_equals_ledger_sum", not mismatch, f"현재고 = 수불 합 불일치 {len(mismatch)}개 품목 {mismatch[:5]}")
        neg = [i for i, q in closing.items() if q < 0]
        check("no_negative_stock", not neg, f"음수 재고 {len(neg)}개 품목 {neg[:5]}")
        dt, ct = m.get_first("SELECT coalesce(sum(debit_total),0), coalesce(sum(credit_total),0) FROM mart_daily_journal WHERE entry_date = %s", parameters=(ds,))
        check("journal_balanced", dt == ct, f"차변 {dt} / 대변 {ct}")
        if fails:
            raise AirflowFailException("품질 검사 실패: " + " | ".join(fails))

    ex = extract()
    v = validate_source(ex)
    loaded = transform_load(ex, v)
    dq_checks(ex, loaded)


daily_item_mart()
