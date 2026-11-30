#!/usr/bin/env python3
"""슬로 쿼리 실험 측정. 사용: measure.py before|after
1) 케이스별 순차 30회 지연(p50/p95)  2) 8스레드 20초 처리량·p95  3) pg_stat_statements 상위  4) EXPLAIN (ANALYZE, BUFFERS) 저장"""
import json, os, subprocess, sys, time
sys.argv_saved = sys.argv[:]
src = open(os.path.join(os.path.dirname(__file__), "load.py")).read().replace("\nmain()\n", "\n")
g = {"__file__": os.path.join(os.path.dirname(__file__), "load.py")}; exec(src, g)
call, login, pct = g["call"], g["login"], g["pct"]
phase = sys.argv_saved[1]
tag = sys.argv_saved[2] if len(sys.argv_saved) > 2 else phase
only = sys.argv_saved[3].split(",") if len(sys.argv_saved) > 3 else None
OUT = os.path.join(os.path.dirname(__file__), "..", "..", "results", "observability-2")
HOT = 21

def psql(sql, tuples=False):
    a = ["docker", "exec", "-i", "erp-obs-db", "psql", "-U", "erp", "-d", "erp"] + (["-At"] if tuples else [])
    return subprocess.run(a, input=sql, capture_output=True, text=True).stdout

after_id = psql(f"select id from stock_ledger where item_id={HOT} order by id offset 249999 limit 1;", True).strip()
cases = {
    "C1_ledger_summary_30d": ("/api/reports/ledger-summary?from=2025-03-01&to=2025-03-31", None),
    "C2_ledger_page_offset_250k": (f"/api/stock-ledger/page?itemId={HOT}&page=5000&size=50", f"/api/stock-ledger/keyset?itemId={HOT}&afterId={after_id}&size=50"),
    "C3_item_search_ilike": ("/api/items/search?q=003217", None),
}
plans = {
    "C1_ledger_summary_30d": "SELECT item_id, count(*) AS moves, sum(change_qty) AS net_qty FROM stock_ledger WHERE move_date BETWEEN '2025-03-01' AND '2025-03-31' GROUP BY item_id ORDER BY moves DESC, item_id LIMIT 20",
    "C2_ledger_page_offset_250k": f"SELECT id, change_qty, balance_after, ref_type, move_date FROM stock_ledger WHERE item_id = {HOT} ORDER BY id LIMIT 50 OFFSET 250000",
    "C2_ledger_keyset": f"SELECT id, change_qty, balance_after, ref_type, move_date FROM stock_ledger WHERE item_id = {HOT} AND id > {after_id} ORDER BY id LIMIT 50",
    "C3_item_search_ilike": "SELECT id, code, name FROM item WHERE name ILIKE '%003217%' ORDER BY id LIMIT 50",
}
tok = login()
def serial(path, n=30):
    for _ in range(3): call("GET", path, token=tok, timeout=120)
    lat = []; body = None
    for _ in range(n):
        s, d, ms, _ = call("GET", path, token=tok, timeout=120); assert s == 200, (s, path); lat.append(ms); body = d
    return {"p50_ms": round(pct(lat, 50), 1), "p95_ms": round(pct(lat, 95), 1)}, body

def concurrent(path, secs=20, threads=8):
    import threading
    lat = []; lock = threading.Lock(); stop = time.time() + secs
    def w():
        while time.time() < stop:
            s, d, ms, _ = call("GET", path, token=tok, timeout=120)
            with lock: lat.append(ms)
    ts = [threading.Thread(target=w) for _ in range(threads)]; t0 = time.time()
    [t.start() for t in ts]; [t.join() for t in ts]
    return {"requests": len(lat), "rps": round(len(lat) / (time.time() - t0), 1), "p95_ms": round(pct(lat, 95), 1)}

psql("select pg_stat_statements_reset();")
res = {"phase": phase, "cases": {}}
bodies = {}
for name, (path, fast) in cases.items():
    if only and name not in only: continue
    use = fast if (phase == "after" and fast) else path
    s, b = serial(use); c = concurrent(use)
    res["cases"][name] = {"endpoint": use, "serial": s, "concurrent_8threads_20s": c}
    bodies[name] = b
    print(name, use, s, c, flush=True)
top = psql("""select round(total_exec_time::numeric,0) total_ms, calls, round(mean_exec_time::numeric,2) mean_ms,
 round(100*shared_blks_hit/nullif(shared_blks_hit+shared_blks_read,0),1) hit_pct, shared_blks_read, left(regexp_replace(query,'\\s+',' ','g'),110) q
 from pg_stat_statements where query ilike '%stock_ledger%' or query ilike '%from item%' order by total_exec_time desc limit 6;""")
open(f"{OUT}/{tag}_pg_stat_statements.txt", "w").write(top); print(top)
for name, sql in plans.items():
    if only and not any(name.startswith(o) for o in only): continue
    if phase == "before" and name == "C2_ledger_keyset": continue
    if phase == "after" and name == "C2_ledger_page_offset_250k": pass
    out = psql("EXPLAIN (ANALYZE, BUFFERS, COSTS OFF) " + sql + ";")
    open(f"{OUT}/plans/{tag}_{name}.txt", "w").write(out)
json.dump(res, open(f"{OUT}/{tag}.json", "w"), ensure_ascii=False, indent=1)
# 같은 결과인지: C2 는 page(offset) 와 keyset 의 첫 행 id 비교
if phase == "after" and not only:
    off = psql(f"SELECT id FROM stock_ledger WHERE item_id={HOT} ORDER BY id LIMIT 50 OFFSET 250000;", True).split()
    ks = [r["id"] for r in json.loads(bodies["C2_ledger_page_offset_250k"])]
    print("keyset == offset rows:", [int(x) for x in off] == ks)
