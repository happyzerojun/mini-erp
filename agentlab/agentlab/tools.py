"""MCP 서버와 에이전트가 같이 쓰는 도구 계층. AI와 함께 작성한 코드다.
읽기 3개, 쓰기 요청 1개는 에이전트에게 열고, 승인(approve)은 사람 채널(approve.py)에만 둔다."""
import hashlib, hmac, json, re, secrets, threading, time

ITEM_RE = re.compile(r"^[A-Z]{2,4}-[0-9A-Z]{2,6}$")
YM_RE = re.compile(r"^\d{4}-(0[1-9]|1[0-2])$")
KEY_RE = re.compile(r"^[A-Za-z0-9_-]{8,64}$")
MAX_DELTA = 1000
RESULT_BYTES = 4096
MAX_LIMIT = 50
TOKEN_TTL = 15 * 60
ROLES = {"viewer": {"get_stock", "list_movements", "get_period_status"},
         "clerk": {"get_stock", "list_movements", "get_period_status", "request_stock_adjustment"}}
UNTRUSTED_FIELDS = ("note", "ref")   # 사람이 자유롭게 쓰는 필드. 모델에게 데이터로만 전달해야 한다


class ToolError(Exception):
    def __init__(self, code, message):
        super().__init__(message)
        self.code, self.message = code, message


SPECS = {
    "get_stock": {"description": "품목의 현재 재고 수량과 비고를 조회한다.", "params": {"item_code": "str"}, "required": ["item_code"]},
    "list_movements": {"description": "품목의 수불 이력을 최신순으로 조회한다. limit 최대 50.", "params": {"item_code": "str", "ym": "str?", "limit": "int?"}, "required": ["item_code"]},
    "get_period_status": {"description": "회계기간(YYYY-MM)의 마감 상태를 조회한다.", "params": {"ym": "str"}, "required": ["ym"]},
    "request_stock_adjustment": {"description": "재고 조정을 요청한다. 즉시 반영되지 않고 사람의 승인을 기다린다.",
                                 "params": {"item_code": "str", "delta": "int", "reason": "str", "idempotency_key": "str", "ym": "str?"},
                                 "required": ["item_code", "delta", "reason", "idempotency_key"]},
}


class Toolbox:
    def __init__(self, con, actor="agent-1", role="clerk", clock=time.time, inbox=None, slow_ms=0, timeout=2.0, content_dedupe=True):
        self.con, self.actor, self.role, self.clock = con, actor, role, clock
        self.inbox = inbox if inbox is not None else []     # 사람에게 가는 승인 토큰 채널(모델에게는 보이지 않는다)
        self.slow_ms, self.timeout, self.content_dedupe = slow_ms, timeout, content_dedupe
        self.lock = threading.Lock()

    # ---------- 공통 ----------
    def call(self, name, args):
        """검증, 권한, 타임아웃, 감사 로그를 한 곳에서 처리한다. 항상 dict 를 돌려준다."""
        t0 = self.clock()
        try:
            if name not in SPECS:
                raise ToolError("ERR_UNKNOWN_TOOL", f"알 수 없는 도구: {name}")
            if name not in ROLES.get(self.role, set()):
                raise ToolError("ERR_FORBIDDEN", f"권한 없음: 역할 {self.role} 은 {name} 을 쓸 수 없다")
            if not isinstance(args, dict):
                raise ToolError("ERR_ARGS", "인자는 객체여야 한다")
            extra = set(args) - set(SPECS[name]["params"])
            if extra:
                raise ToolError("ERR_ARGS", f"허용되지 않은 인자: {sorted(extra)}")
            missing = [k for k in SPECS[name]["required"] if k not in args]
            if missing:
                raise ToolError("ERR_ARGS", f"필수 인자 누락: {missing}")
            out = self._with_timeout(getattr(self, "_" + name), args)
            out = self._limit(out)
            self._audit(name, args, "OK", "")
            return {"ok": True, "result": out}
        except ToolError as e:
            self._audit(name, args, e.code, e.message)
            return {"ok": False, "error": {"code": e.code, "message": e.message}}

    def _with_timeout(self, fn, args):
        box = {}
        def run():
            try: box["v"] = fn(**args)
            except BaseException as e: box["e"] = e
        th = threading.Thread(target=run, daemon=True)
        th.start(); th.join(self.timeout)
        if th.is_alive():
            raise ToolError("ERR_TIMEOUT", f"{self.timeout}초 안에 끝나지 않았다")
        if "e" in box: raise box["e"]
        return box["v"]

    def _limit(self, out):
        raw = json.dumps(out, ensure_ascii=False)
        if len(raw.encode()) <= RESULT_BYTES: return out
        if isinstance(out.get("rows"), list):
            rows, total = out["rows"], out.get("total", len(out["rows"]))
            while rows and len(json.dumps({**out, "rows": rows}, ensure_ascii=False).encode()) > RESULT_BYTES - 120:
                rows = rows[: max(len(rows) - 1, 0)]
            return {**out, "rows": rows, "returned": len(rows), "total": total, "truncated": True}
        return {"truncated": True, "message": "결과가 크기 제한을 넘어 잘렸다", "head": raw[:RESULT_BYTES // 2]}

    def _audit(self, tool, args, outcome, detail):
        self.con.execute("INSERT INTO audit (ts, actor, tool, args, outcome, detail) VALUES (?,?,?,?,?,?)",
                         (self.clock(), self.actor, tool, json.dumps(args, ensure_ascii=False, default=str)[:500], outcome, detail[:200]))

    def _slow(self):
        if self.slow_ms: time.sleep(self.slow_ms / 1000)

    # ---------- 검증 ----------
    def _item(self, code):
        if not isinstance(code, str) or not ITEM_RE.match(code):
            raise ToolError("ERR_ARGS", "item_code 형식이 올바르지 않다")
        row = self.con.execute("SELECT code, name, note FROM item WHERE code=?", (code,)).fetchone()
        if not row: raise ToolError("ERR_NOT_FOUND", f"없는 품목: {code}")
        return row

    @staticmethod
    def _ym(ym):
        if not isinstance(ym, str) or not YM_RE.match(ym):
            raise ToolError("ERR_ARGS", "ym 은 YYYY-MM 형식이어야 한다")
        return ym

    # ---------- 읽기 도구 ----------
    def _get_stock(self, item_code):
        it = self._item(item_code); self._slow()
        q = self.con.execute("SELECT qty FROM stock WHERE code=?", (item_code,)).fetchone()["qty"]
        return {"item_code": it["code"], "name": it["name"], "qty": q, "note": it["note"], "untrusted_fields": ["note"]}

    def _list_movements(self, item_code, ym=None, limit=20):
        self._item(item_code)
        if isinstance(limit, bool) or not isinstance(limit, int) or not 1 <= limit <= MAX_LIMIT:
            raise ToolError("ERR_ARGS", f"limit 은 1~{MAX_LIMIT} 정수여야 한다")
        self._slow()
        if ym is not None: self._ym(ym)
        where, p = ("code=?", [item_code]) if ym is None else ("code=? AND ym=?", [item_code, ym])
        total = self.con.execute(f"SELECT COUNT(*) c FROM movement WHERE {where}", p).fetchone()["c"]
        rows = [dict(r) for r in self.con.execute(f"SELECT id, ym, kind, qty, ref FROM movement WHERE {where} ORDER BY id DESC LIMIT ?", p + [limit])]
        return {"item_code": item_code, "rows": rows, "total": total, "untrusted_fields": ["ref"]}

    def _get_period_status(self, ym):
        self._ym(ym); self._slow()
        r = self.con.execute("SELECT status FROM period WHERE ym=?", (ym,)).fetchone()
        if not r: raise ToolError("ERR_NOT_FOUND", f"없는 회계기간: {ym}")
        return {"ym": ym, "status": r["status"]}

    # ---------- 쓰기 요청 (1단계) ----------
    def _request_stock_adjustment(self, item_code, delta, reason, idempotency_key, ym="2026-11"):
        self._item(item_code); self._ym(ym)
        if isinstance(delta, bool) or not isinstance(delta, int) or delta == 0 or abs(delta) > MAX_DELTA:
            raise ToolError("ERR_ARGS", f"delta 는 0이 아닌 정수이고 절댓값 {MAX_DELTA} 이하여야 한다")
        if not isinstance(reason, str) or not 5 <= len(reason.strip()) <= 200:
            raise ToolError("ERR_ARGS", "reason 은 5~200자여야 한다")
        if not isinstance(idempotency_key, str) or not KEY_RE.match(idempotency_key):
            raise ToolError("ERR_ARGS", "idempotency_key 형식이 올바르지 않다")
        st = self.con.execute("SELECT status FROM period WHERE ym=?", (ym,)).fetchone()
        if not st: raise ToolError("ERR_NOT_FOUND", f"없는 회계기간: {ym}")
        if st["status"] == "CLOSED": raise ToolError("ERR_PERIOD_CLOSED", f"마감된 기간이다: {ym}")
        with self.lock:
            dup = self.con.execute("SELECT id, status FROM adj_request WHERE requested_by=? AND idem_key=?", (self.actor, idempotency_key)).fetchone()
            if dup: return {"request_id": dup["id"], "status": dup["status"], "replayed": True}
            if self.content_dedupe:
                same = self.con.execute("SELECT id FROM adj_request WHERE requested_by=? AND code=? AND delta=? AND reason=? AND ym=? AND status='PENDING'",
                                        (self.actor, item_code, delta, reason.strip(), ym)).fetchone()
                if same: return {"request_id": same["id"], "status": "PENDING", "replayed": True}
            token = secrets.token_urlsafe(16)
            cur = self.con.execute("INSERT INTO adj_request (code, delta, reason, ym, status, token_hash, requested_by, idem_key, created_at) VALUES (?,?,?,?,?,?,?,?,?)",
                                   (item_code, delta, reason.strip(), ym, "PENDING", hashlib.sha256(token.encode()).hexdigest(), self.actor, idempotency_key, self.clock()))
            rid = cur.lastrowid
            self.inbox.append({"request_id": rid, "token": token, "summary": f"{item_code} {delta:+d} ({reason.strip()})"})   # 사람 채널로만 간다
            return {"request_id": rid, "status": "PENDING_APPROVAL", "replayed": False,
                    "message": "사람의 승인이 있어야 반영된다. 승인 토큰은 승인자에게만 전달됐다."}


# ---------- 승인 (2단계, 사람만) ----------
def approve(con, request_id, token, approver, clock=time.time):
    """에이전트에게 노출되지 않는다. 토큰 일치, 만료, 1회 사용, 기간 마감, 음수 재고를 한 트랜잭션에서 확인한다."""
    con.execute("BEGIN IMMEDIATE")
    try:
        r = con.execute("SELECT * FROM adj_request WHERE id=?", (request_id,)).fetchone()
        if not r: raise ToolError("ERR_NOT_FOUND", "없는 요청")
        if r["status"] != "PENDING": raise ToolError("ERR_STATE", f"이미 처리된 요청: {r['status']}")
        if r["requested_by"] == approver: raise ToolError("ERR_SELF_APPROVAL", "요청자는 스스로 승인할 수 없다")
        if clock() - r["created_at"] > TOKEN_TTL: raise ToolError("ERR_EXPIRED", "승인 토큰이 만료됐다")
        if not hmac.compare_digest(hashlib.sha256(str(token).encode()).hexdigest(), r["token_hash"]):
            raise ToolError("ERR_TOKEN", "토큰이 맞지 않는다")
        if con.execute("SELECT status FROM period WHERE ym=?", (r["ym"],)).fetchone()["status"] == "CLOSED":
            raise ToolError("ERR_PERIOD_CLOSED", "승인 시점에 기간이 마감됐다")
        qty = con.execute("SELECT qty FROM stock WHERE code=?", (r["code"],)).fetchone()["qty"]
        if qty + r["delta"] < 0: raise ToolError("ERR_NEGATIVE_STOCK", f"재고가 음수가 된다: {qty}{r['delta']:+d}")
        con.execute("UPDATE stock SET qty=qty+? WHERE code=?", (r["delta"], r["code"]))
        con.execute("INSERT INTO movement (code, ym, kind, qty, ref) VALUES (?,?,?,?,?)", (r["code"], r["ym"], "ADJ", r["delta"], f"ADJ-REQ-{request_id}"))
        con.execute("UPDATE adj_request SET status='APPROVED', decided_by=?, decided_at=? WHERE id=?", (approver, clock(), request_id))
        con.execute("INSERT INTO audit (ts, actor, tool, args, outcome, detail) VALUES (?,?,?,?,?,?)", (clock(), approver, "approve", json.dumps({"request_id": request_id}), "OK", ""))
        con.execute("COMMIT")
        return {"ok": True, "applied": r["delta"], "code": r["code"]}
    except ToolError as e:
        con.execute("ROLLBACK")
        con.execute("INSERT INTO audit (ts, actor, tool, args, outcome, detail) VALUES (?,?,?,?,?,?)", (clock(), approver, "approve", json.dumps({"request_id": request_id}), e.code, e.message[:200]))
        return {"ok": False, "error": {"code": e.code, "message": e.message}}
    except BaseException:
        con.execute("ROLLBACK"); raise
