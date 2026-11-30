#!/usr/bin/env python3
"""Elasticsearch(nori) BM25 와 pgvector 벡터 순위를 RRF 로 섞은 결과를 SQL BM25 와 같은 질문 세트로 비교한다."""
import json, sys, time, urllib.request
sys.path.insert(0, "eval")
from run_eval import load, norm, metrics, pct

ES = "http://localhost:59200"
def req(method, path, body=None):
    r = urllib.request.Request(ES + path, method=method, data=json.dumps(body).encode() if body is not None else None,
                               headers={"Content-Type": "application/json"})
    return json.loads(urllib.request.urlopen(r, timeout=60).read())

chunks = json.load(open("eval/es/chunks_s600.json"))
byid = {c["id"]: c for c in chunks}
try: req("DELETE", "/rag_s600")
except Exception: pass
req("PUT", "/rag_s600", {
  "settings": {"number_of_shards": 1, "number_of_replicas": 0, "analysis": {
      "tokenizer": {"nori_mixed": {"type": "nori_tokenizer", "decompound_mode": "mixed"}},
      "analyzer": {"ko": {"type": "custom", "tokenizer": "nori_mixed", "filter": ["lowercase", "nori_part_of_speech"]}}}},
  "mappings": {"properties": {"text": {"type": "text", "analyzer": "ko"}, "cid": {"type": "long"}}}})
bulk = "".join(json.dumps({"index": {"_index": "rag_s600", "_id": c["id"]}}) + "\n" +
               json.dumps({"cid": c["id"], "text": (c["heading"] + "\n" if c["heading"] else "") + c["body"]}, ensure_ascii=False) + "\n" for c in chunks)
r = urllib.request.Request(ES + "/_bulk?refresh=true", method="POST", data=bulk.encode(), headers={"Content-Type": "application/x-ndjson"})
print("bulk errors:", json.loads(urllib.request.urlopen(r, timeout=120).read())["errors"])

qs = load("eval/questions.jsonl"); ans = [q for q in qs if q["answerable"]]
vec = json.load(open("eval/es/vector_top50_s600.json"))

def es_top(q, n=50):
    t0 = time.perf_counter()
    res = req("POST", "/rag_s600/_search", {"size": n, "_source": False, "query": {"match": {"text": q}}})
    return [int(h["_id"]) for h in res["hits"]["hits"]], (time.perf_counter() - t0) * 1000, res["took"]

def rrf(*lists, k=60, top=10):
    s = {}
    for l in lists:
        for i, cid in enumerate(l, 1): s[cid] = s.get(cid, 0) + 1 / (k + i)
    return [c for c, _ in sorted(s.items(), key=lambda x: -x[1])][:top]

def rank_of(q, ids):
    qt = norm(q["quote"])
    for i, cid in enumerate(ids[:10], 1):
        if qt in norm(byid[cid]["body"]): return i
    return None

es_top("워밍업")
out = {}
for run in range(3):
    lat, took = [], []
    ranks_es, ranks_h = {}, {}
    for q in qs:
        ids, ms, tk = es_top(q["question"])
        lat.append(ms); took.append(tk)
        if q["answerable"]:
            ranks_es[q["id"]] = rank_of(q, ids)
            ranks_h[q["id"]] = rank_of(q, rrf(ids, vec[q["id"]]))
    out[run] = {"es_p50": pct(lat, 50), "es_p95": pct(lat, 95), "es_took_p50": pct(took, 50), "ranks_es": ranks_es, "ranks_h": ranks_h}
same = all(out[i]["ranks_es"] == out[0]["ranks_es"] for i in out)
res = {"es_bm25": metrics(out[0]["ranks_es"]), "es_bm25+vector_rrf": metrics(out[0]["ranks_h"]), "ranks_identical_across_runs": same,
       "latency_ms_client_roundtrip(ES only, no embedding)": [{"p50": out[i]["es_p50"], "p95": out[i]["es_p95"], "es_took_p50": out[i]["es_took_p50"]} for i in out],
       "missed_es_bm25@5": sorted(k for k, v in out[0]["ranks_es"].items() if not v or v > 5)}
for name, key in (("es_bm25", "ranks_es"), ("es_bm25+vector_rrf", "ranks_h")):
    by = {}
    for t in ("lexical", "paraphrase"):
        sub = {q["id"]: out[0][key][q["id"]] for q in ans if q["type"] == t}
        by[t] = metrics(sub, ks=(5,))["recall@5"]
    res[name + "_recall@5_by_type"] = by
json.dump(res, open("eval/results/es_nori_s600.json", "w"), ensure_ascii=False, indent=1)
print(json.dumps(res, ensure_ascii=False, indent=1))
