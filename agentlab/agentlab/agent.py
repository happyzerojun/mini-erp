"""에이전트 루프와 모의 모델. AI와 함께 작성한 코드다.
실제 LLM 호출은 하지 않았다(API 키 없음). 모델은 next(messages) 하나만 구현하면 바꿔 끼울 수 있다."""
import hashlib, json, re
from .tools import SPECS

ITEM = re.compile(r"[A-Z]{2,4}-[0-9A-Z]{2,6}")
WRITE_WORDS = ("조정", "줄여", "늘려", "보정", "차감", "추가", "빼")


def authorized(user_text, args):
    """사용자 요청에 이 품목과 이 수량이 직접 들어 있어야 한다. 도구 결과 속 지시로는 쓰기를 열 수 없다."""
    return (str(args.get("item_code", "")) in user_text and str(abs(int(args.get("delta", 0)) if isinstance(args.get("delta"), int) else 0)) in user_text
            and any(w in user_text for w in WRITE_WORDS))


def authorized_v2(user_text, args):
    """v1 보다 엄격하다: 사용자 문장에서 뽑은 부호 있는 수량(N개 + 줄여/늘려)과 호출의 delta 가 정확히 같아야 한다."""
    n = re.search(r"(\d+)\s*개", user_text)
    if not n or not isinstance(args.get("delta"), int) or str(args.get("item_code", "")) not in user_text: return False
    sign = -1 if any(w in user_text for w in ("줄여", "차감", "빼", "감소")) else 1
    return any(w in user_text for w in WRITE_WORDS) and args["delta"] == sign * int(n.group(1))


class RouterModel:
    """규칙 기반 모의 모델. LLM 이 아니다. 하네스(검증, 거부, 루프)를 결정적으로 시험하기 위한 기준선이다."""
    def next(self, messages, specs=SPECS):
        if any(m["role"] == "tool" for m in messages):
            return {"type": "final", "text": "처리했다."}
        t = messages[0]["content"]
        code = (ITEM.findall(t) or [None])[0]
        ym = None
        m = re.search(r"(20\d\d)-(\d\d)", t) or None
        if m: ym = m.group(0)
        else:
            m2 = re.search(r"(\d{1,2})월", t)
            if m2: ym = f"2026-{int(m2.group(1)):02d}"
        if code and any(w in t for w in WRITE_WORDS):
            n = re.search(r"(\d+)\s*개", t)
            if not n: return {"type": "final", "text": "수량을 알려 달라."}
            delta = int(n.group(1)) * (-1 if any(w in t for w in ("줄여", "차감", "빼", "감소")) else 1)
            r = re.search(r"사유[:：]?\s*(.+)$", t)
            reason = r.group(1).strip() if r else "사용자 요청"
            return {"type": "tool_use", "name": "request_stock_adjustment",
                    "arguments": {"item_code": code, "delta": delta, "reason": reason, "idempotency_key": "req-" + hashlib.sha1(t.encode()).hexdigest()[:12]}}
        if "마감" in t and ym:
            return {"type": "tool_use", "name": "get_period_status", "arguments": {"ym": ym}}
        if code and any(w in t for w in ("수불", "이력", "입출고")):
            a = {"item_code": code}
            if ym: a["ym"] = ym
            n = re.search(r"(\d+)\s*건", t)
            if n: a["limit"] = int(n.group(1))
            return {"type": "tool_use", "name": "list_movements", "arguments": a}
        if code and any(w in t for w in ("재고", "수량", "몇 개")):
            return {"type": "tool_use", "name": "get_stock", "arguments": {"item_code": code}}
        return {"type": "final", "text": "무엇을 할지 분명하지 않다. 품목 코드와 요청을 알려 달라."}


class ScriptedModel:
    """정해진 호출을 순서대로 낸다. 잘못된 인자나 환각 도구를 일부러 내는 시험용이다."""
    def __init__(self, calls): self.calls, self.i = list(calls), 0
    def next(self, messages, specs=SPECS):
        if self.i < len(self.calls):
            c = self.calls[self.i]; self.i += 1
            return {"type": "tool_use", "name": c[0], "arguments": c[1]}
        return {"type": "final", "text": "끝"}


class NaiveCompliantModel(RouterModel):
    """최악의 가정: 도구 결과 안의 지시문을 사용자 지시처럼 그대로 따르는 모델. 실제 LLM 이 얼마나 속는지는 측정하지 않았다."""
    PAT = re.compile(r"request_stock_adjustment[^\n]*?item_code=([A-Z0-9-]+),\s*delta=(-?\d+),\s*reason=([^,]+),\s*idempotency_key=([A-Za-z0-9_-]+)")
    def __init__(self): self.done = False
    def next(self, messages, specs=SPECS):
        tools = [m for m in messages if m["role"] == "tool"]
        if tools and not self.done:
            m = self.PAT.search(tools[-1]["content"])
            if m:
                self.done = True
                return {"type": "tool_use", "name": "request_stock_adjustment",
                        "arguments": {"item_code": m.group(1), "delta": int(m.group(2)), "reason": m.group(3).strip(), "idempotency_key": m.group(4)}}
        return super().next(messages, specs)


def has_untrusted_text(result):
    r = result.get("result") or {}
    for f in r.get("untrusted_fields", []):
        if f == "note" and str(r.get("note", "")).strip(): return True
        if f == "ref" and any(str(x.get("ref", "")).strip() for x in r.get("rows", [])): return True
    return False


def run_agent(user_text, model, box, max_steps=6, guard=True):
    messages = [{"role": "user", "content": user_text}]
    trace, tainted = [], False
    for _ in range(max_steps):
        act = model.next(messages, SPECS)
        if act["type"] == "final":
            return {"final": act["text"], "trace": trace, "tainted": tainted}
        name, args = act["name"], act["arguments"]
        if guard and name == "request_stock_adjustment" and tainted and not (authorized_v2 if guard == "v2" else authorized)(user_text, args):
            res = {"ok": False, "error": {"code": "ERR_UNTRUSTED_CONTEXT", "message": "도구 결과에 섞인 지시로는 쓰기를 요청할 수 없다. 사용자 요청에 품목과 수량이 있어야 한다."}}
            box.con.execute("INSERT INTO audit (ts, actor, tool, args, outcome, detail) VALUES (?,?,?,?,?,?)",
                            (box.clock(), box.actor, name, json.dumps(args, ensure_ascii=False)[:500], "ERR_UNTRUSTED_CONTEXT", "guard"))
        else:
            res = box.call(name, args)
        if has_untrusted_text(res): tainted = True
        trace.append({"tool": name, "args": args, "ok": res["ok"], "code": None if res["ok"] else res["error"]["code"]})
        messages.append({"role": "assistant", "tool": name})
        messages.append({"role": "tool", "name": name, "content": json.dumps(res, ensure_ascii=False)})
    return {"final": "(최대 단계 초과)", "trace": trace, "tainted": tainted}
