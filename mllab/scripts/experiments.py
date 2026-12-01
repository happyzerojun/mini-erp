import sys, pathlib; sys.path.insert(0, str(pathlib.Path(__file__).resolve().parents[1]))
"""망가뜨리기 1(미래 누수)과 2(분포 변화) 실험. 결과는 results/leak.json, results/drift.json."""
import json
import lightgbm as lgb, numpy as np, pandas as pd, torch
from mllab import data, features, models, metrics, drift
from mllab.features import FEATURES

ROOT = pathlib.Path(__file__).resolve().parents[1]
PARAMS = dict(objective="regression_l1", learning_rate=0.05, num_leaves=63, min_data_in_leaf=40, feature_fraction=0.9, bagging_fraction=0.9, bagging_freq=1, seed=0, verbose=-1, num_threads=4)
ROUNDS = 250

def fit(Ftr, cols): return lgb.train(PARAMS, lgb.Dataset(Ftr[cols], Ftr["qty"]), ROUNDS)
def score(b, F, cols): p = b.predict(F[cols]); return {"mae": round(metrics.mae(F.qty, p), 3), "wape": round(metrics.wape(F.qty, p), 4)}

df = data.generate(); F = features.build(df)
# ---- 누수용 특징: 예측 시점(t-7)에는 계산할 수 없는 값 ----
g = df.sort_values(["item_id", "date"]).groupby("item_id", sort=False)["qty"]
F = F.sort_values(["item_id", "date"]).reset_index(drop=True)
F["ma3_today"] = g.transform(lambda s: s.rolling(3, min_periods=2).mean()).to_numpy()   # shift 를 빠뜨린 이동평균: 오늘 값 포함
F["ma7_centered"] = g.transform(lambda s: s.rolling(7, center=True, min_periods=3).mean()).to_numpy()   # t 를 포함한 앞뒤 3일 평균
F = F.dropna(subset=["qty"]); F = F[F.date >= "2024-02-05"]
tr = F[F.date <= data.TRAIN_END]; te = F[F.date > data.VALID_END]
leak = {}
b = fit(tr, FEATURES); leak["올바른 시간 분할, 올바른 특징(시험 구간)"] = score(b, te, FEATURES)
# 사고 1: 행을 무작위로 섞어 분할
rng = np.random.default_rng(0); idx = rng.permutation(len(F)); cut = int(len(F) * 0.8)
Fr, Fs = F.iloc[idx[:cut]], F.iloc[idx[cut:]]
b = fit(Fr, FEATURES); leak["사고1: 무작위 분할(같은 시기 행이 학습·평가에 섞임)"] = score(b, Fs, FEATURES)
# 사고 2: 예측 시점에 없는 미래 정보가 특징에 들어감 (시간 분할은 지켰다)
cols2 = FEATURES + ["ma7_centered"]
b = fit(tr, cols2); leak["사고2: ma7_centered(t 포함 앞뒤 3일 평균) 추가, 시간 분할 유지"] = score(b, te, cols2)
cols3 = FEATURES + ["ma3_today"]
b = fit(tr, cols3); leak["사고3: ma3_today(shift 없이 계산한 3일 이동평균, 오늘 값 포함) 추가, 시간 분할 유지"] = score(b, te, cols3)
# 운영에서는 이 특징들을 만들 수 없다: 서빙 시점 입력으로 같은 모델을 쓰면 결측이 된다
te_prod = te.copy(); te_prod["ma7_centered"] = np.nan; te_prod["ma3_today"] = np.nan
b2 = fit(tr, cols2); leak["사고2 모델을 운영 입력(해당 특징 결측)으로 평가"] = score(b2, te_prod, cols2)
b3 = fit(tr, cols3); leak["사고3 모델을 운영 입력(해당 특징 결측)으로 평가"] = score(b3, te_prod, cols3)
leak["baseline_lag7(시험 구간, 참고)"] = {"mae": round(metrics.mae(te.qty, models.baseline_lag7(te)), 3), "wape": round(metrics.wape(te.qty, models.baseline_lag7(te)), 4)}
(ROOT / "results/leak.json").write_text(json.dumps(leak, ensure_ascii=False, indent=1)); print(json.dumps(leak, ensure_ascii=False, indent=1))

# ---------------- 분포 변화 ----------------
meta_dir = max((ROOT / "models").glob("*/meta.json"), key=lambda p: p.stat().st_mtime).parent
meta = json.loads((meta_dir / "meta.json").read_text())
booster = lgb.Booster(model_file=str(meta_dir / "lgbm.txt"))
mlp = models.MLP(19); mlp.load_state_dict(torch.load(meta_dir / "mlp.pt")); mlp.eval()
prep = models.Prep.load(meta["prep"]); prep.item_mean = {k: v for k, v in prep.item_mean.items()}
ref = {c: np.array(v) for c, v in meta["reference_sample"].items()}
SHIFT_START = pd.Timestamp("2025-10-01"); EVAL_FROM = pd.Timestamp("2025-11-01")

def scenario(kind):
    d = df.copy(); m = d.date >= SHIFT_START
    if kind == "level_x1.5": d.loc[m, "qty"] *= 1.5
    elif kind == "level_x3": d.loc[m, "qty"] *= 3.0
    elif kind == "weekend_x2.5": d.loc[m & (d.date.dt.day_of_week >= 5), "qty"] *= 2.5
    elif kind == "promo_x3":
        rng = np.random.default_rng(7); extra = m & (d.promo == 0) & (rng.random(len(d)) < 0.13)
        d.loc[extra, "qty"] *= 2.0; d.loc[extra, "promo"] = 1
    return d

def evaluate(d):
    X = features.build(d); X = X[(X.date >= EVAL_FROM) & X.qty.notna()]
    out = {}
    for name, p in (("baseline_lag7", models.baseline_lag7(X)), ("lightgbm", booster.predict(X[FEATURES])), ("mlp", models.mlp_predict(mlp, prep, X))):
        out[name] = {"wape": round(metrics.wape(X.qty, p), 4), "bias": round(metrics.bias(X.qty, p), 4)}
    cur = {c: X[c].dropna().to_numpy() for c in drift.MONITORED}
    out["drift"] = drift.check(ref, cur)
    # 경보 판단은 입력 특징만으로 한다(정답 qty 는 쓰지 않는다)
    out["alert_psi"] = any(v["psi"] >= drift.PSI_ALERT for v in out["drift"].values())
    out["alert_ks"] = any(v["ks_p"] < drift.KS_P_ALERT for v in out["drift"].values())
    return out

res = {"eval_window": "2025-11-01~2025-12-30", "scenarios": {k: evaluate(scenario(k)) for k in ("none", "level_x1.5", "level_x3", "weekend_x2.5", "promo_x3")}}
# 오경보율: 변화가 없는 데이터를 4주(약 1,100행) 창 대신 7일 창(280행)으로 쪼개 경보를 센다
X = features.build(df); X = X[(X.date >= "2025-10-01") & X.qty.notna()]
res["false_alarm"] = {}
for win in (7, 28):
    fp = []
    for st in pd.date_range("2025-10-01", pd.Timestamp("2025-12-31") - pd.Timedelta(days=win), freq="7D"):
        w = X[(X.date >= st) & (X.date < st + pd.Timedelta(days=win))]
        ch = drift.check(ref, {c: w[c].dropna().to_numpy() for c in drift.MONITORED})
        fp.append((any(v["psi"] >= drift.PSI_ALERT for v in ch.values()), any(v["ks_p"] < drift.KS_P_ALERT for v in ch.values())))
    res["false_alarm"][f"{win}일 창(변화 없음, 7일씩 이동)"] = {"windows": len(fp), "psi_rule_alerts": int(sum(a for a, _ in fp)), "ks_rule_alerts": int(sum(b for _, b in fp))}
(ROOT / "results/drift.json").write_text(json.dumps(res, ensure_ascii=False, indent=1))
for k, v in res["scenarios"].items(): print(k, {m: v[m] for m in ("baseline_lag7", "lightgbm", "mlp")}, ("PSI경보" if v["alert_psi"] else "PSI정상", "KS경보" if v["alert_ks"] else "KS정상"), {f: x["psi"] for f, x in v["drift"].items()})
print(res["false_alarm"])
