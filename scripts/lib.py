"""실험 스크립트 공용: Airflow CLI, psql, 변수 설정, DAG 실행 대기."""
import json
import subprocess
import sys

sys.path.insert(0, "scripts")
from run_dag import af, run_state, tasks  # noqa: E402,F401


def psql(db: str, sql: str) -> list[list[str]]:
    out = subprocess.run(["docker", "exec", "-i", "erp-airflow-pg", "psql", "-U", "erp", "-d", db, "-At", "-F", "\t"], input=sql,
                         capture_output=True, text=True)
    if out.returncode:
        raise RuntimeError(out.stderr)
    return [ln.split("\t") for ln in out.stdout.strip().splitlines() if ln]


def setvar(k: str, v: str) -> None:
    af("variables", "set", k, v)


def reset_mart() -> None:
    psql("erp_mart", "TRUNCATE stg_ledger, stg_journal, mart_daily_item, mart_daily_journal, mart_daily_item_naive, dq_result, pipeline_alert, load_audit")


def wait_run(dag: str, run_id: str, timeout: int = 900) -> dict:
    import time
    t0 = time.time()
    while time.time() - t0 < timeout:
        time.sleep(3)
        r = run_state(dag, run_id)
        if r and r["state"] in ("success", "failed"):
            break
    r = run_state(dag, run_id) or {}
    return {"state": r.get("state"), "start": r.get("start_date"), "end": r.get("end_date"), "tasks": tasks(dag, run_id)}


def trigger(dag: str, ds: str, run_id: str) -> dict:
    af("dags", "trigger", dag, "-e", ds, "-r", run_id)
    r = run_state(dag, run_id)
    assert r and r["execution_date"].startswith(ds), f"트리거 실패(같은 날짜 실행이 이미 있나?): {dag} {ds} {run_id} {r}"
    return wait_run(dag, run_id)


def clear(dag: str, ds: str, only_failed: bool = False) -> None:
    args = ["tasks", "clear", dag, "-s", ds, "-e", ds, "-y"] + (["-f"] if only_failed else [])
    af(*args)


def snapshot_mart(ds: str, table: str = "mart_daily_item") -> dict:
    r = psql("erp_mart", f"""SELECT count(*), coalesce(sum(moves),0), count(DISTINCT item_id),
        md5(coalesce(string_agg(item_id||':'||received_qty||':'||shipped_qty||':'||moves||':'||closing_qty, ',' ORDER BY item_id, received_qty, closing_qty), ''))
        FROM {table} WHERE move_date = '{ds}'""")[0]
    stg = psql("erp_mart", f"SELECT count(*) FROM stg_ledger WHERE ds = '{ds}'")[0][0]
    jr = psql("erp_mart", f"SELECT count(*), coalesce(sum(debit_total),0), coalesce(sum(credit_total),0) FROM mart_daily_journal WHERE entry_date = '{ds}'")[0]
    return {"mart_rows": int(r[0]), "sum_moves": int(r[1]), "distinct_items": int(r[2]), "md5": r[3], "stg_rows": int(stg),
            "journal_rows": int(jr[0]), "journal_debit": int(jr[1]), "journal_credit": int(jr[2])}


def dq(ds: str) -> list[dict]:
    return [{"check": a, "passed": b == "t", "detail": c} for a, b, c in psql("erp_mart", f"SELECT check_name, passed, detail FROM dq_result WHERE ds = '{ds}' ORDER BY id")]


def alerts(ds: str) -> list[dict]:
    return [{"kind": a, "task": b, "try": c, "message": d} for a, b, c, d in psql("erp_mart", f"SELECT kind, task_id, coalesce(try_number::text,''), left(message,80) FROM pipeline_alert WHERE ds = '{ds}' ORDER BY id")]


def dump(path: str, obj) -> None:
    json.dump(obj, open(path, "w"), ensure_ascii=False, indent=1, default=str)
    print(json.dumps(obj, ensure_ascii=False, indent=1, default=str))
