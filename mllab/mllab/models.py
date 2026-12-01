"""모델 정의와 학습. AI와 함께 작성한 코드다."""
import warnings
import lightgbm as lgb
import numpy as np
import pandas as pd
import torch
from torch import nn
from .features import FEATURES
from .metrics import mae

LAG_COLS = ["lag_7", "lag_14", "lag_21", "lag_28", "ma7", "ma28", "std28"]
N_ITEMS = 40


# ---------- 베이스라인 ----------
def baseline_lag7(F):
    p = F["lag_7"].copy()
    return p.fillna(F["ma7"]).fillna(F["ma28"]).fillna(0).to_numpy()

def baseline_ma7(F):
    return F["ma7"].fillna(F["ma28"]).fillna(F["lag_7"]).fillna(0).to_numpy()

def ets_forecast(df, test_dates, hist_days=120):
    """품목별 가법 계절(7일) 지수평활. 예측 시점(t-7)마다 다시 적합해서 t 를 예측한다(rolling origin). 프로모션 정보는 쓰지 않는다."""
    from statsmodels.tsa.holtwinters import ExponentialSmoothing
    out = {}
    for item, g in df.groupby("item_id"):
        s = g.set_index("date")["qty"].asfreq("D")
        for d in test_dates:
            o = d - pd.Timedelta(days=7)
            h = s.loc[o - pd.Timedelta(days=hist_days - 1):o].interpolate(limit_direction="both")
            with warnings.catch_warnings():
                warnings.simplefilter("ignore")
                try:
                    m = ExponentialSmoothing(h.to_numpy(), seasonal_periods=7, trend=None, seasonal="add", initialization_method="estimated").fit()
                    out[(item, d)] = float(max(m.forecast(7)[-1], 0))
                except Exception:
                    out[(item, d)] = float(h.iloc[-7:].mean())
    return out


# ---------- LightGBM ----------
def train_lgbm(Ftr, Fva, seed=0):
    best = None
    for leaves in (15, 31, 63):
        params = dict(objective="regression_l1", learning_rate=0.05, num_leaves=leaves, min_data_in_leaf=40, feature_fraction=0.9, bagging_fraction=0.9, bagging_freq=1, seed=seed, verbose=-1, num_threads=4)
        dtr = lgb.Dataset(Ftr[FEATURES], Ftr["qty"]); dva = lgb.Dataset(Fva[FEATURES], Fva["qty"])
        b = lgb.train(params, dtr, 1500, valid_sets=[dva], callbacks=[lgb.early_stopping(50, verbose=False)])
        m = mae(Fva["qty"], b.predict(Fva[FEATURES], num_iteration=b.best_iteration))
        if best is None or m < best[0]: best = (m, leaves, b)
    return best[2], {"num_leaves": best[1], "best_iteration": best[2].best_iteration, "valid_mae": best[0]}


# ---------- MLP ----------
class MLP(nn.Module):
    """입력: 수치 특징(표준화됨), 품목 번호. 출력: 수요 예측(원 단위). expm1 까지 그래프 안에 넣어 ONNX 로 그대로 내보낸다."""
    def __init__(self, n_num, hidden=64, emb=4):
        super().__init__()
        self.emb = nn.Embedding(N_ITEMS, emb)
        self.net = nn.Sequential(nn.Linear(n_num + emb, hidden), nn.ReLU(), nn.Linear(hidden, hidden), nn.ReLU(), nn.Linear(hidden, 1))
    def forward(self, x, item):
        z = self.net(torch.cat([x, self.emb(item)], dim=1)).squeeze(1)
        return torch.exp(torch.clamp(z, min=0.0, max=12.0)) - 1.0


class Prep:
    """결측 채움, log1p, 표준화. 학습 구간 통계만 쓴다(미래 누수 방지)."""
    def fit(self, F):
        self.item_mean = F.groupby("item_id")["qty"].mean().to_dict()
        X = self._raw(F)
        self.mu, self.sd = X.mean(0), X.std(0) + 1e-6
        return self
    def _raw(self, F):
        fill = F["item_id"].map(self.item_mean).to_numpy(float)
        parts = []
        for c in LAG_COLS:
            v = F[c].to_numpy(float).copy()
            v = np.where(np.isnan(v), fill if c != "std28" else 0.3 * fill, v)
            parts.append(np.log1p(np.maximum(v, 0)))
        miss7 = F["lag_7"].isna().to_numpy(float)
        dow = np.eye(7)[F["dow"].to_numpy(int)]
        parts += [F["promo"].to_numpy(float), F["promo_lag7"].fillna(0).to_numpy(float), miss7, F["sin_y"].to_numpy(float), F["cos_y"].to_numpy(float)]
        return np.column_stack(parts + [dow])
    def transform(self, F):
        return ((self._raw(F) - self.mu) / self.sd).astype(np.float32), F["item_no"].to_numpy(np.int64)
    def state(self): return {"item_mean": self.item_mean, "mu": self.mu.tolist(), "sd": self.sd.tolist()}
    @classmethod
    def load(cls, s):
        p = cls(); p.item_mean, p.mu, p.sd = s["item_mean"], np.array(s["mu"]), np.array(s["sd"]); return p


def train_mlp(Ftr, Fva, seed=0, epochs=80, patience=10):
    torch.manual_seed(seed); np.random.seed(seed)
    prep = Prep().fit(Ftr)
    Xtr, Itr = prep.transform(Ftr); Xva, Iva = prep.transform(Fva)
    ytr = torch.tensor(np.log1p(Ftr["qty"].to_numpy(float)), dtype=torch.float32)
    model = MLP(Xtr.shape[1])
    opt = torch.optim.AdamW(model.parameters(), lr=2e-3, weight_decay=1e-4)
    Xt, It = torch.tensor(Xtr), torch.tensor(Itr)
    best = (1e18, None, 0); bad = 0
    for ep in range(epochs):
        model.train(); perm = torch.randperm(len(Xt))
        for i in range(0, len(perm), 256):
            idx = perm[i:i + 256]
            z = model.net(torch.cat([Xt[idx], model.emb(It[idx])], 1)).squeeze(1)
            loss = torch.nn.functional.l1_loss(z, ytr[idx])
            opt.zero_grad(); loss.backward(); opt.step()
        model.eval()
        with torch.no_grad(): pv = model(torch.tensor(Xva), torch.tensor(Iva)).numpy()
        m = mae(Fva["qty"], pv)
        if m < best[0]: best = (m, {k: v.clone() for k, v in model.state_dict().items()}, ep); bad = 0
        else:
            bad += 1
            if bad >= patience: break
    model.load_state_dict(best[1]); model.eval()
    return model, prep, {"valid_mae": best[0], "best_epoch": best[2], "hidden": 64}


def mlp_predict(model, prep, F):
    X, I = prep.transform(F)
    with torch.no_grad(): return model(torch.tensor(X), torch.tensor(I)).numpy()
