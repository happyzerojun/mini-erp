#!/usr/bin/env python3
"""새 날짜 3개를 각각 한 번씩 처음부터 실행해 DAG 실행 시간과 태스크 시간을 잰다(백필 30건과 별도)."""
from lib import dump, psql, setvar, trigger

DAG = "daily_item_mart"
setvar("load_mode", "idempotent"); setvar("inject_fault", "none"); setvar("skip_validate", "false")
res = []
for ds in ("2026-09-05", "2026-09-06", "2026-09-07"):
    rid = f"timing_{ds}"
    r = trigger(DAG, ds, rid)
    d = psql("airflow", f"SELECT round(extract(epoch FROM end_date - start_date)::numeric, 1) FROM dag_run WHERE dag_id='{DAG}' AND run_id='{rid}'")[0][0]
    t = psql("airflow", f"SELECT task_id, round(duration::numeric, 2) FROM task_instance WHERE dag_id='{DAG}' AND run_id='{rid}' ORDER BY start_date")
    res.append({"ds": ds, "state": r["state"], "dag_run_seconds": float(d), "tasks": {a: float(b) for a, b in t}})
dump("results/timing_3runs.json", res)
