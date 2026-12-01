"""AI와 함께 작성한 코드다. 구조화 로그(JSON)에 trace_id 를 넣는 공통 도구."""
import json, sys, time, uuid

def new_trace_id(): return uuid.uuid4().hex[:16]

def log(service, level, **kw):
    print(json.dumps({"ts": round(time.time(), 3), "service": service, "level": level, **kw}, ensure_ascii=False), file=sys.stdout, flush=True)
