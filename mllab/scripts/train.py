"""학습·평가·모델 등록. 사용: uv run python scripts/train.py"""
import sys, pathlib; sys.path.insert(0, str(pathlib.Path(__file__).resolve().parents[1]))
import hashlib, json, pathlib, shutil, time
import numpy as np, pandas as pd, torch
from mllab import data, features, models, metrics
from mllab.features import FEATURES

ROOT = pathlib.Path(__file__).resolve().parents[1]
t0 = time.time()
df = data.generate(); F = features.build(df)
F = F.dropna(subset=["qty"])
Ftr, Fva, Fte = [F[(F.date >= a) & (F.date <= b)] for a, b in (("2024-01-01", data.TRAIN_END), ("2025-07-01", data.VALID_END), ("2025-10-01", "2025-12-31"))]
Ftr = Ftr[Ftr.date >= "2024-02-05"]          # 28일 창이 다 차기 전 행은 학습에서 제외
res = {"rows": {"train": len(Ftr), "valid": len(Fva), "test": len(Fte)}, "seed": 42}
preds = {}
for name, fn in (("baseline_lag7", models.baseline_lag7), ("baseline_ma7", models.baseline_ma7)):
    for part, X in (("valid", Fva), ("test", Fte)): preds.setdefault(part, {})[name] = fn(X)

print("ETS..."); ets = models.ets_forecast(df, sorted(set(Fva.date) | set(Fte.date)))
for part, X in (("valid", Fva), ("test", Fte)): preds[part]["ets_weekly"] = np.array([ets[(i, d)] for i, d in zip(X.item_id, X.date)])
print("LightGBM..."); booster, lg_info = models.train_lgbm(Ftr, Fva)
for part, X in (("valid", Fva), ("test", Fte)): preds[part]["lightgbm"] = booster.predict(X[FEATURES], num_iteration=booster.best_iteration)
print("MLP..."); mlp, prep, ml_info = models.train_mlp(Ftr, Fva)
for part, X in (("valid", Fva), ("test", Fte)): preds[part]["mlp"] = models.mlp_predict(mlp, prep, X)

res["metrics"] = {}
for part, X in (("valid", Fva), ("test", Fte)):
    res["metrics"][part] = {k: {"mae": round(metrics.mae(X.qty, p), 3), "wape": round(metrics.wape(X.qty, p), 4), "bias": round(metrics.bias(X.qty, p), 4)} for k, p in preds[part].items()}
res["lgbm"], res["mlp"] = lg_info, ml_info
res["seconds"] = round(time.time() - t0, 1)

# 모델 등록: 파일 해시가 버전이다
tmp = ROOT / "models" / "_tmp"; shutil.rmtree(tmp, ignore_errors=True); tmp.mkdir(parents=True)
booster.save_model(str(tmp / "lgbm.txt"), num_iteration=booster.best_iteration)
torch.save(mlp.state_dict(), tmp / "mlp.pt")
x, i = prep.transform(Fva.head(4))
torch.onnx.export(mlp, (torch.tensor(x), torch.tensor(i)), str(tmp / "mlp.onnx"), input_names=["x", "item"], output_names=["y"], dynamic_axes={"x": {0: "b"}, "item": {0: "b"}, "y": {0: "b"}}, opset_version=17, dynamo=False)
h = hashlib.sha256()
for f in ("lgbm.txt", "mlp.pt"): h.update((tmp / f).read_bytes())
ver = h.hexdigest()[:12]
ref = {c: Ftr[c].dropna().to_numpy() for c in ("lag_7", "ma7", "ma28", "std28")}
meta = {"version": ver, "features": FEATURES, "prep": prep.state(), "test_metrics": res["metrics"]["test"], "valid_mae_sigma": {k: float(np.mean(np.abs(Fva.qty - preds["valid"][k]))) for k in preds["valid"]},
        "reference": {c: np.quantile(v, np.linspace(0, 1, 101)).round(4).tolist() for c, v in ref.items()}, "reference_sample": {c: v[:: max(1, len(v) // 2000)].round(3).tolist() for c, v in ref.items()}}
(tmp / "meta.json").write_text(json.dumps(meta))
dst = ROOT / "models" / ver; shutil.rmtree(dst, ignore_errors=True); tmp.rename(dst)
res["model_version"] = ver
(ROOT / "results").mkdir(exist_ok=True)
(ROOT / "results/metrics.json").write_text(json.dumps(res, ensure_ascii=False, indent=1))
pd.concat([pd.DataFrame({"part": part, "item_id": X.item_id.values, "date": X.date.values, "qty": X.qty.values, **preds[part]}) for part, X in (("valid", Fva), ("test", Fte))]).to_csv(ROOT / "results/preds.csv", index=False)
print(json.dumps(res["metrics"], ensure_ascii=False, indent=1)); print(lg_info, ml_info, ver, res["seconds"], "s")
