"""입력 분포 드리프트 감지. 학습 구간 분포를 기준으로 PSI(10분위 구간)와 KS 검정을 계산한다. AI와 함께 작성한 코드다."""
import numpy as np
from scipy.stats import ks_2samp

PSI_ALERT, KS_P_ALERT = 0.2, 1e-3
MONITORED = ("lag_7", "ma7", "ma28", "std28")


def psi(ref, cur, bins=10):
    ref, cur = np.asarray(ref, float), np.asarray(cur, float)
    ref, cur = ref[~np.isnan(ref)], cur[~np.isnan(cur)]
    edges = np.unique(np.quantile(ref, np.linspace(0, 1, bins + 1)))
    edges[0], edges[-1] = -np.inf, np.inf
    r = np.histogram(ref, edges)[0] / len(ref)
    c = np.histogram(cur, edges)[0] / max(len(cur), 1)
    r, c = np.clip(r, 1e-4, None), np.clip(c, 1e-4, None)
    return float(np.sum((c - r) * np.log(c / r)))


def check(reference, current):
    """reference, current: {feature: array}. 특징별 PSI, KS p값, 경보 여부."""
    out = {}
    for f in MONITORED:
        if f not in current or len(current[f]) < 30: continue
        p = psi(reference[f], current[f]); ks = ks_2samp(reference[f], current[f])
        out[f] = {"psi": round(p, 4), "ks_stat": round(float(ks.statistic), 4), "ks_p": float(ks.pvalue), "alert": bool(p >= PSI_ALERT or ks.pvalue < KS_P_ALERT)}
    return out
