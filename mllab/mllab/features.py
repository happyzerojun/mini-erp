"""예측 시점은 예측 대상일 t 의 7일 전(t-7)이다. t-7 까지의 정보와 t 의 프로모션 일정만 쓴다. AI와 함께 작성한 코드다."""
import numpy as np
import pandas as pd

H = 7
FEATURES = ["lag_7", "lag_14", "lag_21", "lag_28", "ma7", "ma28", "std28", "promo", "promo_lag7", "dow", "month", "sin_y", "cos_y", "item_no"]
HIST_LEN = 28


def build(df):
    """패널 전체에 대한 벡터화 특징. df: item_id, date, qty, promo (품목별로 달력이 비어 있지 않아야 한다)."""
    df = df.sort_values(["item_id", "date"]).reset_index(drop=True)
    g = df.groupby("item_id", sort=False)["qty"]
    out = df[["item_id", "date", "qty", "promo"]].copy()
    for k in (7, 14, 21, 28): out[f"lag_{k}"] = g.shift(k)
    sh = g.shift(H)
    out["ma7"] = sh.groupby(df["item_id"]).transform(lambda s: s.rolling(7, min_periods=3).mean())
    out["ma28"] = sh.groupby(df["item_id"]).transform(lambda s: s.rolling(28, min_periods=10).mean())
    out["std28"] = sh.groupby(df["item_id"]).transform(lambda s: s.rolling(28, min_periods=10).std())
    out["promo_lag7"] = df.groupby("item_id", sort=False)["promo"].shift(H)
    out["dow"] = out["date"].dt.day_of_week
    out["month"] = out["date"].dt.month
    doy = out["date"].dt.day_of_year.to_numpy()
    out["sin_y"], out["cos_y"] = np.sin(2 * np.pi * doy / 365.25), np.cos(2 * np.pi * doy / 365.25)
    out["item_no"] = out["item_id"].str.slice(4).astype(int)
    return out


def from_history(item_id, target_date, history, promo, promo_at_origin):
    """온라인 추론용 한 행. history: t-34..t-7 의 28일 출고량(맨 끝이 t-7), 결측은 NaN. 학습 특징과 같은 정의여야 한다."""
    h = np.asarray(history, dtype=float)
    assert len(h) == HIST_LEN
    d = pd.Timestamp(target_date)
    doy = d.day_of_year
    def nm(x): return float(np.nanmean(x)) if np.sum(~np.isnan(x)) >= 3 else np.nan
    ok28 = np.sum(~np.isnan(h)) >= 10
    return {"lag_7": h[-1], "lag_14": h[-8], "lag_21": h[-15], "lag_28": h[-22], "ma7": nm(h[-7:]),
            "ma28": float(np.nanmean(h)) if ok28 else np.nan, "std28": float(np.nanstd(h, ddof=1)) if ok28 else np.nan,
            "promo": int(promo), "promo_lag7": int(promo_at_origin), "dow": d.day_of_week, "month": d.month,
            "sin_y": float(np.sin(2 * np.pi * doy / 365.25)), "cos_y": float(np.cos(2 * np.pi * doy / 365.25)), "item_no": int(str(item_id)[4:])}
