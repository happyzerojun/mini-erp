#!/usr/bin/env python3
"""DAG 를 한 번 실행하고 끝날 때까지 기다린 뒤 결과를 JSON 한 줄로 출력한다.
사용: run_dag.py <dag_id> <logical_date YYYY-MM-DD> <run_id> [--clear]   (--clear: 같은 run_id 의 실패 태스크를 지우고 다시 돌린다)"""
import json
import subprocess
import sys
import time


def af(*a):
    return subprocess.run(["scripts/af", *a], capture_output=True, text=True).stdout


def run_state(dag, run_id):
    rows = json.loads(af("dags", "list-runs", "-d", dag, "-o", "json") or "[]")
    r = [x for x in rows if x["run_id"] == run_id]
    return r[0] if r else None


def tasks(dag, run_id):
    out = {}
    for ln in af("tasks", "states-for-dag-run", dag, run_id, "-o", "json").strip() and json.loads(af("tasks", "states-for-dag-run", dag, run_id, "-o", "json")):
        out[ln["task_id"]] = ln["state"]
    return out


if __name__ == "__main__":
    dag, ds, run_id = sys.argv[1:4]
    t0 = time.time()
    if "--clear" in sys.argv:
        af("tasks", "clear", dag, "-s", ds, "-e", ds, "-y", "-f")   # 실패한 태스크만
    else:
        af("dags", "trigger", dag, "-e", ds, "-r", run_id)
    while time.time() - t0 < 900:
        time.sleep(3)
        r = run_state(dag, run_id)
        if r and r["state"] in ("success", "failed"):
            break
    r = run_state(dag, run_id) or {}
    print(json.dumps({"run_id": run_id, "ds": ds, "state": r.get("state"), "start": r.get("start_date"), "end": r.get("end_date"),
                      "tasks": tasks(dag, run_id), "wall_s": round(time.time() - t0, 1)}, ensure_ascii=False))
