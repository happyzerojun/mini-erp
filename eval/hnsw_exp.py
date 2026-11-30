#!/usr/bin/env python3
"""HNSW 매개변수(m, ef_construction, ef_search)를 바꿔 가며 정확 검색 대비 겹침(ANN recall@10)과 지연을 잰다."""
import json, re, sys, urllib.parse, urllib.request
sys.path.insert(0, __file__.rsplit("/", 1)[0])
from run_eval import get, load, norm, pct, metrics

BASE = "http://localhost:8090"; PROFILE = sys.argv[1] if len(sys.argv) > 1 else "s300"
qs = load("eval/questions.jsonl")
ans = [q for q in qs if q["answerable"]]

def post(path, **p):
    url = BASE + path + "?" + urllib.parse.urlencode(p)
    return json.loads(urllib.request.urlopen(urllib.request.Request(url, method="POST"), timeout=300).read())

exact = {q["id"]: [h["chunkId"] for h in get(BASE, "/api/search", q=q["question"], mode="exact", k=10, profile=PROFILE)["hits"]] for q in qs}
rows = []
for m, efc in [(4, 8), (8, 32), (16, 64), (32, 128)]:
    b = post("/api/admin/hnsw", profile=PROFILE, m=m, efc=efc)
    for ef in (5, 10, 20, 40, 100):
        get(BASE, "/api/search", q="워밍업", mode="vector", profile=PROFILE, efSearch=ef)
        ov, took, ranks = [], [], {}
        for q in qs:
            r = get(BASE, "/api/search", q=q["question"], mode="vector", k=10, profile=PROFILE, efSearch=ef)
            ids = [h["chunkId"] for h in r["hits"]]
            ov.append(len(set(ids) & set(exact[q["id"]])) / 10)
            took.append(r["tookMs"])
            if q["answerable"]:
                qt = norm(q["quote"]); rk = None
                for i, h in enumerate(r["hits"][:5], 1):
                    if qt in norm(h["body"]): rk = i; break
                ranks[q["id"]] = rk
        rec5 = sum(1 for v in ranks.values() if v) / len(ranks)
        rows.append({"m": m, "ef_construction": efc, "ef_search": ef, "build_ms": b["buildMs"], "ann_recall@10_vs_exact": round(sum(ov) / len(ov), 4),
                     "question_recall@5": round(rec5, 4), "p50_ms": pct(took, 50), "p95_ms": pct(took, 95)})
        print(rows[-1], flush=True)
post("/api/admin/hnsw", profile=PROFILE, m=16, efc=64)  # 기본값으로 되돌림
json.dump({"profile": PROFILE, "rows": rows}, open(f"eval/results/hnsw_{PROFILE}.json", "w"), ensure_ascii=False, indent=1)
