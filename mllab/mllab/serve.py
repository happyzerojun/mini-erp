"""FastAPI 예측 서버. 입력 스키마 검증, 모델 버전(파일 해시), 드리프트 점검, 리로드(롤백 반영). AI와 함께 작성한 코드다."""
import collections, datetime as dt, os
from typing import Literal
import numpy as np
import pandas as pd
from fastapi import FastAPI, HTTPException
from pydantic import BaseModel, Field, field_validator
from . import drift, features, registry
from .bundle import Bundle
from .models import N_ITEMS

app = FastAPI(title="재고 수요 예측(가상 데이터 실습)")
STATE = {"bundle": None}
RECENT = collections.deque(maxlen=3000)      # 최근 입력의 모니터링 특징


class PredictRequest(BaseModel):
    item_id: str = Field(pattern=r"^ITM-\d{3}$")
    target_date: dt.date
    history: list[float | None] = Field(min_length=28, max_length=28, description="target_date-34 ~ target_date-7 의 일별 출고량, 결측은 null")
    promo: bool
    promo_at_origin: bool
    model: Literal["lightgbm", "mlp", "mlp_onnx"] = "lightgbm"

    @field_validator("item_id")
    @classmethod
    def known_item(cls, v):
        if int(v[4:]) >= N_ITEMS: raise ValueError("등록되지 않은 품목")
        return v

    @field_validator("history")
    @classmethod
    def sane(cls, v):
        for x in v:
            if x is not None and not (0 <= x <= 1_000_000): raise ValueError("출고량은 0 이상 1,000,000 이하")
        if sum(x is not None for x in v) < 10: raise ValueError("유효한 값이 10일 이상 필요하다")
        return v


class BatchRequest(BaseModel):
    items: list[PredictRequest] = Field(min_length=1, max_length=5000)


def bundle() -> Bundle:
    if STATE["bundle"] is None:
        cur = registry.read()["current"]
        if not cur: raise HTTPException(503, "등록된 모델이 없다")
        STATE["bundle"] = Bundle(cur)
    return STATE["bundle"]


def _frame(reqs):
    rows = [features.from_history(r.item_id, r.target_date, [np.nan if x is None else x for x in r.history], r.promo, r.promo_at_origin) for r in reqs]
    F = pd.DataFrame(rows); F["item_id"] = [r.item_id for r in reqs]
    for r_, f in zip(rows, F.to_dict("records")):
        RECENT.append({c: r_[c] for c in drift.MONITORED})
    return F


@app.get("/health")
def health(): return {"status": "ok", "version": bundle().version}

@app.get("/model")
def model_info():
    b = bundle(); r = registry.read()
    return {"version": b.version, "integrity_ok": registry.verify(b.version), "previous": r["previous"], "test_metrics": b.meta["test_metrics"]}

@app.post("/predict")
def predict(req: PredictRequest):
    b = bundle(); F = _frame([req])
    return {"item_id": req.item_id, "target_date": req.target_date, "prediction": float(b.predict(F, req.model)[0]), "model": req.model, "version": b.version}

@app.post("/predict/batch")
def predict_batch(req: BatchRequest):
    b = bundle(); models = {r.model for r in req.items}
    if len(models) != 1: raise HTTPException(422, "한 번의 배치에는 모델을 하나만 쓴다")
    F = _frame(req.items)
    return {"version": b.version, "model": models.pop(), "predictions": [float(x) for x in b.predict(F, req.items[0].model)]}

@app.get("/drift")
def drift_report(min_rows: int = 280):
    if len(RECENT) < min_rows: return {"status": "insufficient", "rows": len(RECENT), "min_rows": min_rows}
    cur = {c: np.array([r[c] for r in RECENT], float) for c in drift.MONITORED}
    rep = drift.check(bundle().reference, cur)
    return {"status": "alert" if any(v["psi"] >= drift.PSI_ALERT for v in rep.values()) else "ok", "rule": f"PSI>={drift.PSI_ALERT}", "rows": len(RECENT), "features": rep}

@app.post("/admin/reload")
def reload():
    """registry.json 이 가리키는 current 를 다시 읽는다. 롤백은 CLI(python -m mllab.registry_cli rollback) 뒤에 이 호출로 반영한다."""
    STATE["bundle"] = None; RECENT.clear()
    return {"version": bundle().version}
