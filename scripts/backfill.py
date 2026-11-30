#!/usr/bin/env python3
"""과거 30일 백필(2026-10-31 ~ 2026-11-29)을 한 번에 돌리고, 실행별·태스크별 시간을 메타데이터 DB 에서 읽는다."""
import statistics
import time

from lib import af, dump, psql, reset_mart, setvar

DAG, S, E = "daily_item_mart", "2026-10-31", "2026-11-29"
reset_mart(); setvar("load_mode", "idempotent"); setvar("inject_fault", "none"); setvar("skip_validate", "false")
t0 = time.time()
out = af("dags", "backfill", DAG, "-s", S, "-e", E, "--reset-dagruns", "-y")
wall = time.time() - t0
runs = psql("airflow", f"""SELECT run_id, state, extract(epoch FROM end_date - start_date) FROM dag_run
                           WHERE dag_id = '{DAG}' AND execution_date >= '{S}' AND execution_date <= '{E} 23:59' ORDER BY execution_date""")
durs = [float(r[2]) for r in runs]
tasks = psql("airflow", f"""SELECT task_id, round(avg(duration)::numeric, 2), round(max(duration)::numeric, 2) FROM task_instance
                            WHERE dag_id = '{DAG}' AND run_id IN (SELECT run_id FROM dag_run WHERE dag_id = '{DAG}' AND execution_date >= '{S}' AND execution_date <= '{E} 23:59') GROUP BY task_id ORDER BY 2 DESC""")
mart = psql("erp_mart", "SELECT count(DISTINCT move_date), count(*), sum(moves) FROM mart_daily_item")[0]
dqs = psql("erp_mart", "SELECT count(*), sum(passed::int) FROM dq_result")[0]
alerts = psql("erp_mart", "SELECT kind, count(*) FROM pipeline_alert GROUP BY 1")
src = psql("erp_src", f"SELECT count(*) FROM stock_ledger WHERE move_date BETWEEN '{S}' AND '{E}'")[0][0]
dump("results/backfill_30d.json", {
    "range": [S, E], "wall_seconds": round(wall, 1), "runs": len(runs), "states": sorted({r[1] for r in runs}),
    "dag_run_seconds": {"min": round(min(durs), 1), "median": round(statistics.median(durs), 1), "max": round(max(durs), 1), "sum": round(sum(durs), 1)},
    "task_avg_max_seconds": {t[0]: [float(t[1]), float(t[2])] for t in tasks},
    "mart": {"days": int(mart[0]), "rows": int(mart[1]), "sum_moves": int(mart[2]), "source_rows_in_range": int(src)},
    "dq_checks_total_passed": [int(dqs[0]), int(dqs[1])], "alerts": alerts})
