#!/usr/bin/env python3
"""k6 를 한 번 돌려 핵심 지표를 JSON 한 줄로 낸다.
사용: k6run.py <label> [ENV=VALUE ...]   예: k6run.py base_r500 MODE=const RATE=500 DURATION=40s"""
import json
import os
import subprocess
import sys

label, *kv = sys.argv[1:]
env = {**os.environ, **dict(x.split("=", 1) for x in kv)}
pw = dict(l.strip().split("=", 1) for l in open("jvmload/.env.local") if "=" in l)["ERP_ADMIN_PASSWORD"]
env["ERP_ADMIN_PASSWORD"] = pw
out = f"jvmload/results/k6_{label}.json"
p = subprocess.run(["k6", "run", "--quiet", "--summary-export", out, env.get("K6_SCRIPT", "jvmload/k6/erp.js")], env=env, capture_output=True, text=True)
if not os.path.exists(out):
    sys.exit("k6 실패: " + p.stderr[-500:])
m = json.load(open(out))["metrics"]
d = m["http_req_duration"]
res = {"label": label, "target": kv, "rps": round(m["http_reqs"]["rate"], 1), "p50_ms": round(d["med"], 1), "p95_ms": round(d["p(95)"], 1),
       "p99_ms": round(d["p(99)"], 1), "max_ms": round(d["max"], 1), "failed_rate": round(m["http_req_failed"]["value"], 4),
       "dropped": m.get("dropped_iterations", {}).get("count", 0), "business_409": m.get("business_409", {}).get("count", 0),
       "unexpected": m.get("unexpected_status", {}).get("count", 0), "vus_max": m.get("vus_max", {}).get("value")}
for tag in ("normal", "slow"):
    k = f"http_req_duration{{ep:{tag}}}"
    if k in m:
        res[f"{tag}_p50_ms"], res[f"{tag}_p95_ms"], res[f"{tag}_p99_ms"] = round(m[k]["med"], 1), round(m[k]["p(95)"], 1), round(m[k]["p(99)"], 1)
print(json.dumps(res, ensure_ascii=False), flush=True)
json.dump(res, open(f"jvmload/results/run_{label}.json", "w"), ensure_ascii=False, indent=1)
