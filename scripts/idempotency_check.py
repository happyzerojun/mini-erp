#!/usr/bin/env python3
"""멱등 확인: 같은 날짜를 전체 태스크 다시 실행(clear)해도 마트·스테이징 결과가 같은가. 3회 다시 돌려 체크섬을 비교한다."""
from lib import clear, dump, reset_mart, setvar, snapshot_mart, trigger, wait_run

DS, DAG = "2026-11-12", "daily_item_mart"
reset_mart(); setvar("load_mode", "idempotent"); setvar("inject_fault", "none"); setvar("skip_validate", "false")
r0 = trigger(DAG, DS, "idem0")
snaps = [{"after": "first_run", "state": r0["state"], **snapshot_mart(DS)}]
for i in range(1, 4):
    clear(DAG, DS)
    r = wait_run(DAG, "idem0")
    snaps.append({"after": f"rerun_{i}", "state": r["state"], **snapshot_mart(DS)})
same = len({s["md5"] for s in snaps}) == 1 and len({(s["mart_rows"], s["stg_rows"], s["journal_rows"]) for s in snaps}) == 1
dump("results/idempotency.json", {"date": DS, "all_identical": same, "snapshots": snaps})
