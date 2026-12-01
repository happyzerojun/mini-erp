import json, numpy as np, pandas as pd, pytest, shutil
from fastapi.testclient import TestClient
from mllab import data, features, registry, drift, models
from mllab.serve import app, STATE, RECENT

client = TestClient(app)
df = data.generate(); F = features.build(df)

def req_from_row(item, d, model="lightgbm"):
    s = df[df.item_id == item].set_index("date")
    d = pd.Timestamp(d); o = d - pd.Timedelta(days=7)
    h = s.loc[o - pd.Timedelta(days=27):o, "qty"]
    return {"item_id": item, "target_date": str(d.date()), "history": [None if np.isnan(x) else float(x) for x in h], "promo": bool(s.loc[d, "promo"]), "promo_at_origin": bool(s.loc[o, "promo"]), "model": model}

def test_train_serve_feature_parity():
    """온라인 특징(from_history)이 학습 특징(build)과 같은 값이어야 한다."""
    rows = F[(F.date >= "2025-10-05") & (F.date <= "2025-10-20")].sample(60, random_state=1)
    for _, r in rows.iterrows():
        q = req_from_row(r.item_id, r.date)
        on = features.from_history(q["item_id"], q["target_date"], [np.nan if x is None else x for x in q["history"]], q["promo"], q["promo_at_origin"])
        for c in features.FEATURES:
            a, b = on[c], r[c]
            assert (np.isnan(a) and np.isnan(b)) or abs(a - b) < 1e-9, (c, a, b)

def test_predict_ok_and_versioned():
    r = client.post("/predict", json=req_from_row("ITM-003", "2025-11-12"))
    assert r.status_code == 200 and len(r.json()["version"]) == 12 and r.json()["prediction"] >= 0
    for m in ("mlp", "mlp_onnx"): assert client.post("/predict", json=req_from_row("ITM-003", "2025-11-12", m)).status_code == 200

@pytest.mark.parametrize("patch", [{"item_id": "ITM-999"}, {"item_id": "abc"}, {"history": [1.0] * 27}, {"history": [-5.0] + [1.0] * 27}, {"history": [None] * 28}, {"target_date": "2025-13-45"}, {"model": "gpt"}, {"promo": "maybe"}])
def test_input_validation_rejects(patch):
    assert client.post("/predict", json={**req_from_row("ITM-003", "2025-11-12"), **patch}).status_code == 422

def test_batch_matches_online():
    items = [req_from_row("ITM-%03d" % i, "2025-11-12") for i in range(5)]
    b = client.post("/predict/batch", json={"items": items}).json()["predictions"]
    o = [client.post("/predict", json=i).json()["prediction"] for i in items]
    assert np.allclose(b, o, atol=1e-9)

def test_onnx_matches_torch():
    Fx = F[(F.date >= "2025-10-01") & F.qty.notna()].head(500)
    from mllab.bundle import Bundle
    b = Bundle(registry.read()["current"])
    assert np.max(np.abs(b.predict(Fx, "mlp") - b.predict(Fx, "mlp_onnx"))) < 1e-3

def test_registry_register_rollback_and_tamper(tmp_path, monkeypatch):
    monkeypatch.setattr(registry, "ROOT", tmp_path); monkeypatch.setattr(registry, "REG", tmp_path / "registry.json")
    def mk(tag):
        d = tmp_path / "tmp"; d.mkdir(exist_ok=True); (d / "lgbm.txt").write_text("lgbm" + tag); (d / "mlp.pt").write_text("mlp" + tag)
        v = registry.file_hash(d); d.rename(tmp_path / v); return v
    a, b = mk("A"), mk("B")
    registry.register(a); registry.register(b)
    assert registry.read()["current"] == b and registry.read()["previous"] == a
    assert registry.rollback()["current"] == a            # 롤백: current 와 previous 를 맞바꾼다
    assert registry.rollback()["current"] == b            # 다시 앞으로
    (tmp_path / a / "lgbm.txt").write_text("변조")           # 파일이 바뀌면 해시가 달라져 거부
    assert not registry.verify(a)
    with pytest.raises(ValueError): registry.rollback()
    with pytest.raises(ValueError): registry.register("deadbeef0000")

def test_drift_alerts_only_on_shift():
    ref = {k: np.array(v) for k, v in json.loads((registry.ROOT / registry.read()["current"] / "meta.json").read_text())["reference_sample"].items()}
    ok = drift.check(ref, {k: v[::2] for k, v in ref.items()})
    assert not any(x["psi"] >= drift.PSI_ALERT for x in ok.values())
    sh = drift.check(ref, {k: v * 2.0 for k, v in ref.items()})
    assert all(x["psi"] >= drift.PSI_ALERT for x in sh.values())

def test_drift_endpoint():
    RECENT.clear()
    for i in range(300): client.post("/predict", json={**req_from_row("ITM-%03d" % (i % 40), "2025-11-12"), "history": [200.0 + i % 5] * 28})   # 입력을 일부러 크게 만든다
    assert client.get("/drift").json()["status"] == "alert"
