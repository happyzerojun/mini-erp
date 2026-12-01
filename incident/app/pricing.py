import random, time
from fastapi import FastAPI, Header
from common import log
app = FastAPI()

@app.get("/multiplier/{item_id}")
def multiplier(item_id: int, x_trace_id: str | None = Header(default=None)):
    t = time.perf_counter(); m = round(1 + (item_id % 5) / 100, 2)
    log("pricing", "info", trace_id=x_trace_id, item_id=item_id, latency_ms=round((time.perf_counter() - t) * 1000, 2))
    return {"multiplier": m}
