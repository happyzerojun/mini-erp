import sys, pathlib; sys.path.insert(0, str(pathlib.Path(__file__).resolve().parents[1]))
"""예측을 ERP 안전재고 의사결정에 연결하는 단순 시뮬레이션. 가상 데이터라 실제 효과 주장이 아니다.
정책: 매일 '예상 수요 + 안전재고'까지 재고를 채운다(도착 시점의 재고 현황을 반영하는 단순화). 안전재고 = z × 품목별 오차 표준편차(검증 구간 MAE×1.25).
ERP 고전 방식은 예상 수요 = 최근 28일 평균(ma28), 안전재고 = z × 최근 28일 표준편차(std28)."""
import json
import numpy as np, pandas as pd
from mllab import data, features

ROOT = pathlib.Path(__file__).resolve().parents[1]
P = pd.read_csv(ROOT / "results/preds.csv", parse_dates=["date"])
df = data.generate(); F = features.build(df)[["item_id", "date", "ma28", "std28"]]
T = P[P.part == "test"].merge(F, on=["item_id", "date"], how="left")
V = P[P.part == "valid"]
models = ["baseline_lag7", "ets_weekly", "lightgbm", "mlp"]
sigma = {m: (1.25 * (V.qty - V[m]).abs().groupby(V.item_id).mean()) for m in models}

def simulate(f_fn, ss_fn, z):
    short_days = 0; short_units = 0.0; dem_units = 0.0; inv_sum = 0.0; n = 0
    for item, g in T.sort_values("date").groupby("item_id"):
        inv = 0.0
        for _, r in g.iterrows():
            f = f_fn(r); ss = z * ss_fn(r, item)
            if np.isnan(f) or np.isnan(ss): f, ss = r.qty, 0.0
            a = max(0.0, f + ss - inv); avail = inv + a
            short = max(0.0, r.qty - avail); inv = max(0.0, avail - r.qty)
            short_days += short > 0; short_units += short; dem_units += r.qty; inv_sum += inv; n += 1
    return {"stockout_item_days": int(short_days), "of_item_days": n, "fill_rate": round(1 - short_units / dem_units, 4), "avg_end_inventory_per_item_day": round(inv_sum / n, 1), "avg_daily_demand": round(dem_units / n, 1)}

out = {}
for z in (0.0, 1.28, 1.65):
    row = {"oracle(완벽한 예측, 참고)": simulate(lambda r: r.qty, lambda r, i: 0.0, z),
           "ERP 고전(ma28 + z·std28)": simulate(lambda r: r.ma28, lambda r, i: r.std28, z)}
    for m in models: row[m] = simulate(lambda r, m=m: r[m], lambda r, i, m=m: sigma[m].get(i, np.nan), z)
    out[f"z={z}"] = row
(ROOT / "results/simulation.json").write_text(json.dumps(out, ensure_ascii=False, indent=1))
for z, row in out.items():
    print(z)
    for k, v in row.items(): print(f"  {k:28s} 품절 {v['stockout_item_days']:4d}/{v['of_item_days']}  충족률 {v['fill_rate']:.3f}  평균재고 {v['avg_end_inventory_per_item_day']:6.1f} (일 수요 {v['avg_daily_demand']})")
