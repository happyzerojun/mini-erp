#!/usr/bin/env python3
"""평가 하네스: recall@k, MRR, 거절 정확도, 지연 p50/p95. 표준 라이브러리만 쓴다."""
import argparse, json, re, statistics, sys, time, urllib.parse, urllib.request

def get(base, path, **params):
    url = base + path + "?" + urllib.parse.urlencode({k: v for k, v in params.items() if v is not None})
    try:
        with urllib.request.urlopen(url, timeout=120) as r:
            return json.loads(r.read())
    except urllib.error.HTTPError as e:
        return {"_http": e.code, **json.loads(e.read() or b"{}")}

def norm(s): return re.sub(r"\s+", "", s)

def pct(xs, p):
    xs = sorted(xs)
    if not xs: return None
    i = min(len(xs) - 1, max(0, int(round(p / 100 * len(xs) + 0.5)) - 1))
    return xs[i]

def load(path):
    return [json.loads(l) for l in open(path, encoding="utf-8") if l.strip()]

import os
_CORPUS = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "corpus")
_DOCS = {f: norm(open(os.path.join(_CORPUS, f), encoding="utf-8").read()) for f in os.listdir(_CORPUS) if f.endswith(".md")}

def quality(base, qs, mode, profile, k, ef=None):
    """한 번의 전체 실행. 질문별 정답 순위와 지연을 돌려준다."""
    ranks, dranks, took, embed = {}, {}, [], []
    for q in qs:
        r = get(base, "/api/search", q=q["question"], mode=mode, k=k, profile=profile, efSearch=ef)
        if "_http" in r:
            return {"error": r}
        took.append(r["tookMs"]); embed.append(r["embedMs"])
        if q["answerable"]:
            qt = norm(q["quote"]); rk = None; dk = None
            for i, h in enumerate(r["hits"], 1):
                if rk is None and qt in norm(h["body"]): rk = i
                if dk is None and qt in _DOCS.get(h["doc"], ""): dk = i   # 청크 크기와 무관한 문서 단위 판정
            ranks[q["id"]] = rk; dranks[q["id"]] = dk
    return {"ranks": ranks, "dranks": dranks, "took": took, "embed": embed}

def metrics(ranks, ks=(1, 3, 5, 10)):
    n = len(ranks)
    out = {f"recall@{k}": sum(1 for r in ranks.values() if r and r <= k) / n for k in ks}
    out["mrr@10"] = sum(1 / r for r in ranks.values() if r) / n
    return out

def features(base, qs, mode, profile):
    rows = []
    for q in qs:
        r = get(base, "/api/ask", q=q["question"], mode=mode, profile=profile, minCos=-1, minCov=-1)
        f = r.get("features", {})
        ev = r.get("evidence", "")
        rows.append({"id": q["id"], "answerable": q["answerable"], "cos": f.get("cosine", 0), "cov": f.get("coverage", 0),
                     "evidence_hit": bool(q["answerable"] and norm(q["quote"]) in norm(ev)),
                     "chunk_hit": None})
    return rows

def decide(row, tc, tv): return row["cos"] >= tc and row["cov"] >= tv

def acc(rows, tc, tv):
    ans = [r for r in rows if r["answerable"]]; un = [r for r in rows if not r["answerable"]]
    a = sum(decide(r, tc, tv) for r in ans) / len(ans)       # 답해야 할 질문에 답한 비율
    u = sum(not decide(r, tc, tv) for r in un) / len(un)     # 거절해야 할 질문을 거절한 비율
    return a, u, (a * len(ans) + u * len(un)) / (len(ans) + len(un))

def calibrate(dev):
    best = None
    cs = sorted({round(r["cos"], 3) for r in dev}); vs = sorted({round(r["cov"], 2) for r in dev} | {0.0})
    for tc in [0.0] + cs:
        for tv in vs:
            a, u, t = acc(dev, tc, tv)
            # 거절 정확도 우선, 같으면 답변율, 같으면 더 낮은 임계값
            key = (t, u, a, -tc, -tv)
            if best is None or key > best[0]: best = (key, tc, tv)
    return best[1], best[2]

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--base", default="http://localhost:8090")
    ap.add_argument("--questions", default="eval/questions.jsonl")
    ap.add_argument("--profile", default="s600")
    ap.add_argument("--runs", type=int, default=3)
    ap.add_argument("--modes", default="bm25,vector,hybrid")
    ap.add_argument("--ef", type=int, default=None)
    ap.add_argument("--out", required=True)
    ap.add_argument("--skip-refusal", action="store_true")
    a = ap.parse_args()
    qs = load(a.questions)
    ans = [q for q in qs if q["answerable"]]
    report = {"profile": a.profile, "n_answerable": len(ans), "n_unanswerable": len(qs) - len(ans), "runs": a.runs, "modes": {}}
    for mode in a.modes.split(","):
        get(a.base, "/api/search", q="워밍업", mode=mode, profile=a.profile)  # 첫 호출 JIT 영향 제외
        runs = []
        for _ in range(a.runs):
            runs.append(quality(a.base, qs, mode, a.profile, 10, a.ef))
        if "error" in runs[0]:
            report["modes"][mode] = {"error": runs[0]["error"]}; continue
        m = metrics(runs[0]["ranks"])
        m["doc_recall@5"] = sum(1 for r in runs[0]["dranks"].values() if r and r <= 5) / len(ans)
        same = all(r["ranks"] == runs[0]["ranks"] for r in runs)
        lat = [{"p50": pct(r["took"], 50), "p95": pct(r["took"], 95), "embed_p50": pct(r["embed"], 50)} for r in runs]
        by_type = {}
        for t in ("lexical", "paraphrase"):
            sub = {q["id"]: runs[0]["ranks"][q["id"]] for q in ans if q["type"] == t}
            by_type[t] = metrics(sub, ks=(5,))["recall@5"]
        entry = {"metrics": m, "recall@5_by_type": by_type, "ranks_identical_across_runs": same, "latency_ms_per_run": lat,
                 "missed_ids@5": sorted(i for i, r in runs[0]["ranks"].items() if not r or r > 5)}
        if not a.skip_refusal:
            rows = features(a.base, qs, mode, a.profile)
            ra = [r for r in rows if r["answerable"]]; ru = [r for r in rows if not r["answerable"]]
            dev = ra[0::2] + ru[0::2]; test = ra[1::2] + ru[1::2]   # 정답/거절 질문을 각각 번갈아 나눈다
            tc, tv = calibrate(dev)
            da, du, dt = acc(dev, tc, tv); ta, tu, tt = acc(test, tc, tv)
            ev_hit = sum(r["evidence_hit"] for r in rows if r["answerable"]) / len(ans)
            top1 = [r for r in rows if r["answerable"] and runs[0]["ranks"].get(r["id"]) == 1]
            ev_cond = sum(r["evidence_hit"] for r in top1) / len(top1) if top1 else None
            entry["refusal"] = {"min_cosine": tc, "min_coverage": tv,
                                "dev": {"answer_rate": da, "refusal_acc": du, "overall": dt, "n": len(dev)},
                                "test": {"answer_rate": ta, "refusal_acc": tu, "overall": tt, "n": len(test)},
                                "evidence_contains_gold_quote": ev_hit,
                                "evidence_contains_gold_quote_given_top1_chunk_hit": ev_cond,
                                "n_top1_chunk_hit": len(top1)}
        report["modes"][mode] = entry
    json.dump(report, open(a.out + ".json", "w"), ensure_ascii=False, indent=1)
    print(json.dumps(report, ensure_ascii=False, indent=1))

if __name__ == "__main__":
    main()
