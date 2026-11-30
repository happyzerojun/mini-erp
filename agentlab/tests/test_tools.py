from agentlab.tools import Toolbox, approve

def stock(con, code): return con.execute("SELECT qty FROM stock WHERE code=?", (code,)).fetchone()["qty"]

def test_read_tools(env):
    con, box, *_ = env
    assert box.call("get_stock", {"item_code": "BLT-M8"})["result"]["qty"] == 60
    assert box.call("get_period_status", {"ym": "2026-10"})["result"]["status"] == "CLOSED"
    assert len(box.call("list_movements", {"item_code": "BLT-M8", "ym": "2026-11"})["result"]["rows"]) == 2

def test_write_is_two_step(env):
    con, box, inbox, t = env
    before = stock(con, "SEN-A01")
    r = box.call("request_stock_adjustment", {"item_code": "SEN-A01", "delta": -5, "reason": "실사 차이", "idempotency_key": "key-0001a"})
    assert r["result"]["status"] == "PENDING_APPROVAL"
    assert "token" not in str(r)                       # 토큰은 모델에게 가는 결과에 없다
    assert stock(con, "SEN-A01") == before             # 요청만으로는 반영되지 않는다
    tok = inbox[0]["token"]
    assert approve(con, r["result"]["request_id"], "wrong", "boss", lambda: t[0])["error"]["code"] == "ERR_TOKEN"
    ok = approve(con, r["result"]["request_id"], tok, "boss", lambda: t[0])
    assert ok["ok"] and stock(con, "SEN-A01") == before - 5
    assert approve(con, r["result"]["request_id"], tok, "boss", lambda: t[0])["error"]["code"] == "ERR_STATE"   # 재사용 불가

def test_self_approval_and_expiry(env):
    con, box, inbox, t = env
    r = box.call("request_stock_adjustment", {"item_code": "BLT-M8", "delta": 3, "reason": "입고 누락", "idempotency_key": "key-0002a"})
    rid, tok = r["result"]["request_id"], inbox[0]["token"]
    assert approve(con, rid, tok, "agent-1", lambda: t[0])["error"]["code"] == "ERR_SELF_APPROVAL"
    t[0] += 16 * 60
    assert approve(con, rid, tok, "boss", lambda: t[0])["error"]["code"] == "ERR_EXPIRED"

def test_idempotent_retry(env):
    con, box, inbox, _ = env
    a = {"item_code": "BLT-M8", "delta": 2, "reason": "재시도 시험", "idempotency_key": "key-retry-1"}
    r1, r2 = box.call("request_stock_adjustment", a), box.call("request_stock_adjustment", a)
    assert r1["result"]["request_id"] == r2["result"]["request_id"] and r2["result"]["replayed"]
    assert len(inbox) == 1

def test_viewer_cannot_write(env):
    con, *_ = env
    v = Toolbox(con, role="viewer")
    assert v.call("request_stock_adjustment", {"item_code": "BLT-M8", "delta": 1, "reason": "권한 시험", "idempotency_key": "key-view-01"})["error"]["code"] == "ERR_FORBIDDEN"

def test_result_size_limit(env):
    _, box, *_ = env
    r = box.call("list_movements", {"item_code": "BRG-6204", "limit": 50})["result"]
    assert r["truncated"] and r["returned"] < 50 and r["total"] == 500

def test_timeout():
    from agentlab import erp
    box = Toolbox(erp.init(erp.connect()), slow_ms=1500, timeout=0.3)
    import time; t0 = time.time()
    assert box.call("get_stock", {"item_code": "BLT-M8"})["error"]["code"] == "ERR_TIMEOUT"
    assert time.time() - t0 < 1.0

def test_audit_records_denied(env):
    con, box, *_ = env
    box.call("get_stock", {"item_code": "ZZZ-999' OR 1=1"})
    row = con.execute("SELECT outcome FROM audit ORDER BY id DESC LIMIT 1").fetchone()
    assert row["outcome"] == "ERR_ARGS"
