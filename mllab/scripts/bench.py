import sys, pathlib; sys.path.insert(0, str(pathlib.Path(__file__).resolve().parents[1]))
"""ONNX 와 PyTorch 일치·지연, 온라인과 배치 처리량, HTTP 지연. 결과는 results/bench.json."""
import json, subprocess, time
import httpx, numpy as np, pandas as pd, torch
from mllab import data, features, registry
from mllab.bundle import Bundle
from mllab.features import FEATURES

ROOT = pathlib.Path(__file__).resolve().parents[1]
torch.set_num_threads(1)
b = Bundle(registry.read()["current"])
df = data.generate(); F = features.build(df); F = F[(F.date >= "2025-10-01") & F.qty.notna()].reset_index(drop=True)
X, I = b.prep.transform(F); Xl = F[FEATURES].to_numpy(float)
res = {"version": b.version, "rows": len(F), "machine": "Apple Silicon Mac, 단일 스레드 설정(torch, onnxruntime)"}
pt = b.predict(F, "mlp"); ox = b.predict(F, "mlp_onnx")
res["onnx_vs_torch"] = {"max_abs_diff": float(np.max(np.abs(pt - ox))), "mean_abs_diff": float(np.mean(np.abs(pt - ox))), "max_pred": float(pt.max())}

def pct(xs): xs = np.sort(xs) * 1000; return {"p50_ms": round(float(xs[len(xs) // 2]), 4), "p95_ms": round(float(xs[int(len(xs) * 0.95)]), 4), "p99_ms": round(float(xs[int(len(xs) * 0.99)]), 4)}
def timeit(fn, n=3000):
    for _ in range(100): fn(0)
    out = []
    for k in range(n): t = time.perf_counter(); fn(k); out.append(time.perf_counter() - t)
    return pct(out)
xt, it = torch.tensor(X), torch.tensor(I)
res["single_row_model_only"] = {
    "lightgbm": timeit(lambda k: b.lgbm.predict(Xl[k % len(Xl):k % len(Xl) + 1])),
    "mlp_torch": timeit(lambda k: torch.no_grad()(b.mlp)(xt[k % len(X):k % len(X) + 1], it[k % len(X):k % len(X) + 1])),
    "mlp_onnx": timeit(lambda k: b.onnx.run(None, {"x": X[k % len(X):k % len(X) + 1], "item": I[k % len(X):k % len(X) + 1]})),
}
rows = [F.iloc[k:k + 1] for k in range(500)]
res["single_row_with_features_prep"] = {m: timeit(lambda k, m=m: b.predict(rows[k % 500], m), 1000) for m in ("lightgbm", "mlp", "mlp_onnx")}

def throughput(fn, bs, secs=1.0):
    n = 0; t = time.perf_counter()
    while time.perf_counter() - t < secs: fn(bs); n += bs
    return round(n / (time.perf_counter() - t))
fns = {"lightgbm": lambda n: b.lgbm.predict(Xl[:n]), "mlp_torch": lambda n: torch.no_grad()(b.mlp)(xt[:n], it[:n]), "mlp_onnx": lambda n: b.onnx.run(None, {"x": X[:n], "item": I[:n]})}
res["throughput_rows_per_sec(model_only)"] = {m: {str(bs): throughput(f, bs) for bs in (1, 32, 256, 3000)} for m, f in fns.items()}

# ---- HTTP: 온라인 vs 배치 ----
srv = subprocess.Popen([sys.executable, "-m", "uvicorn", "mllab.serve:app", "--port", "8765", "--log-level", "warning"], cwd=ROOT)
try:
    c = httpx.Client(base_url="http://127.0.0.1:8765", timeout=30)
    for _ in range(100):
        try: c.get("/health"); break
        except Exception: time.sleep(0.2)
    sdf = df.set_index(["item_id", "date"])
    def req(k, m):
        item = "ITM-%03d" % (k % 40); d = pd.Timestamp("2025-11-01") + pd.Timedelta(days=k % 50); o = d - pd.Timedelta(days=7)
        s = df[df.item_id == item].set_index("date")
        h = s.loc[o - pd.Timedelta(days=27):o, "qty"]
        return {"item_id": item, "target_date": str(d.date()), "history": [None if np.isnan(x) else float(x) for x in h], "promo": bool(s.loc[d, "promo"]), "promo_at_origin": bool(s.loc[o, "promo"]), "model": m}
    reqs = {m: [req(k, m) for k in range(1000)] for m in ("lightgbm", "mlp_onnx")}
    http = {}
    for m in reqs:
        for r in reqs[m][:50]: c.post("/predict", json=r)
        ts = []; t0 = time.perf_counter()
        for r in reqs[m][:500]:
            t = time.perf_counter(); assert c.post("/predict", json=r).status_code == 200; ts.append(time.perf_counter() - t)
        http[f"online_{m}"] = {**pct(ts), "requests_per_sec": round(500 / (time.perf_counter() - t0))}
        ds = []
        for _ in range(7):
            t = time.perf_counter(); rr = c.post("/predict/batch", json={"items": reqs[m]}); ds.append(time.perf_counter() - t); assert rr.status_code == 200
        ds.sort(); dt_ = ds[3]
        http[f"batch1000_{m}"] = {"median_total_ms(7회)": round(dt_ * 1000, 1), "min_ms": round(ds[0] * 1000, 1), "rows_per_sec": round(1000 / dt_)}
    res["http"] = http
finally:
    srv.terminate(); srv.wait(timeout=10)
(ROOT / "results/bench.json").write_text(json.dumps(res, ensure_ascii=False, indent=1)); print(json.dumps(res, ensure_ascii=False, indent=1))
