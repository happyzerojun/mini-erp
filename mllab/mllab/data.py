"""가상 수불(품목·일별 출고량) 시계열 생성. 실제 데이터가 아니다. 시드 고정. AI와 함께 작성한 코드다."""
import numpy as np
import pandas as pd

START, DAYS = "2024-01-01", 730
TRAIN_END, VALID_END = "2025-06-30", "2025-09-30"     # 학습 ≤ 2025-06-30 < 검증 ≤ 2025-09-30 < 시험(~2025-12-30)
WEEKDAY = np.array([1.00, 1.05, 1.08, 1.10, 1.20, 0.70, 0.45])   # 월~일 평균 배수. 품목마다 흔들어 쓴다


def generate(seed=42, n_items=40, days=DAYS, missing_rate=0.02):
    rng = np.random.default_rng(seed)
    dates = pd.date_range(START, periods=days, freq="D")
    t = np.arange(days)
    rows = []
    for i in range(n_items):
        base = float(np.exp(rng.normal(np.log(60), 0.7)))                 # 품목별 평균 출고량
        wd = WEEKDAY * np.exp(rng.normal(0, 0.08, 7))
        amp, phase = rng.uniform(0.1, 0.35), rng.uniform(0, 2 * np.pi)
        season = 1 + amp * np.sin(2 * np.pi * t / 365.25 + phase)
        trend = 1 + rng.uniform(-0.1, 0.25) * t / days
        promo = np.zeros(days, dtype=int)
        for s in rng.choice(days - 8, size=rng.integers(8, 14), replace=False):   # 프로모션 구간 3~6일
            promo[s:s + rng.integers(3, 7)] = 1
        lift = rng.uniform(1.6, 2.8)
        mu = base * wd[dates.day_of_week] * season * trend * np.where(promo == 1, lift, 1.0)
        qty = rng.negative_binomial(n=12, p=12 / (12 + mu)).astype(float)       # 평균 mu, 분산 mu + mu²/12
        miss = rng.random(days) < missing_rate                                   # 기록 누락(0이 아니라 결측)
        qty[miss] = np.nan
        rows.append(pd.DataFrame({"item_id": f"ITM-{i:03d}", "date": dates, "qty": qty, "promo": promo}))
    return pd.concat(rows, ignore_index=True)


def split(df):
    """시간 순서 분할. 같은 날짜가 두 집합에 걸치지 않는다."""
    d = df["date"]
    return df[d <= TRAIN_END], df[(d > TRAIN_END) & (d <= VALID_END)], df[d > VALID_END]
