"""일정 속도(open loop)로 요청을 보내고, 초당 성공·실패·지연을 JSONL 로 남긴다. 장애 시간선의 정답 기준(Prometheus 와 독립)이다."""
import asyncio, json, os, time, random
import httpx
from prometheus_client import Counter, Histogram, start_http_server
from common import new_trace_id, log

URL = os.environ.get("TARGET", "http://api:8000"); RATE = float(os.environ.get("RATE", "20")); OUT = os.environ.get("OUT", "/data/loadgen.jsonl")
REQ = Counter("client_requests_total", "클라이언트 관점 요청 수", ["code"])
LAT = Histogram("client_request_duration_seconds", "클라이언트 관점 응답 시간", buckets=(0.05, 0.1, 0.25, 0.5, 1, 2, 5, 10))
sec = {"ok": 0, "fail": 0, "slow": 0, "lat": []}

async def one(c):
    trace = new_trace_id(); t = time.perf_counter(); code = "000"
    try:
        r = await c.get(f"{URL}/items/{random.randint(1, 50)}", headers={"X-Trace-Id": trace}); code = str(r.status_code)
    except Exception: pass
    dt = time.perf_counter() - t
    REQ.labels(code).inc(); LAT.observe(dt)
    good = code == "200"; sec["ok" if good else "fail"] += 1; sec["slow"] += dt > 0.5; sec["lat"].append(dt)

async def flush():
    while True:
        await asyncio.sleep(1)
        l = sorted(sec["lat"]); p95 = l[int(len(l) * 0.95)] if l else 0
        with open(OUT, "a") as f: f.write(json.dumps({"ts": round(time.time(), 2), "ok": sec["ok"], "fail": sec["fail"], "slow": sec["slow"], "p95_s": round(p95, 3)}) + "\n")
        sec.update(ok=0, fail=0, slow=0, lat=[])

async def main():
    start_http_server(9100)
    async with httpx.AsyncClient(timeout=3.0, limits=httpx.Limits(max_connections=200)) as c:
        asyncio.create_task(flush()); nxt = time.perf_counter()
        while True:
            asyncio.create_task(one(c)); nxt += 1 / RATE
            await asyncio.sleep(max(0, nxt - time.perf_counter()))
asyncio.run(main())
