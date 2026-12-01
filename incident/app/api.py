"""erp-api: DB 조회 + 가격 서비스 호출. 시험 환경용 작은 서비스. AI와 함께 작성한 코드다."""
import os, time
import httpx
from fastapi import FastAPI, Header, HTTPException, Request, Response
from prometheus_client import CONTENT_TYPE_LATEST, Counter, Histogram, generate_latest
from psycopg_pool import ConnectionPool
from common import log, new_trace_id

DSN = os.environ.get("DB_DSN", "postgresql://erp:erp@toxiproxy:5433/erp")
PRICING_URL = os.environ.get("PRICING_URL", "http://toxiproxy:8666")
PRICING_TIMEOUT = float(os.environ.get("PRICING_TIMEOUT", "5.0"))      # 개선 전 5초, 포스트모템 액션 뒤 0.8초
PRICING_FALLBACK = os.environ.get("PRICING_FALLBACK", "0") == "1"      # 타임아웃·오류 시 기본 배수 1.0 으로 응답
LEAK_KB = int(os.environ.get("LEAK_KB_PER_REQUEST", "0"))              # 메모리 누수 시뮬레이션
LEAK: list[bytes] = []

REQ = Counter("http_requests_total", "요청 수", ["route", "status"])
LAT = Histogram("http_request_duration_seconds", "응답 시간", ["route"], buckets=(0.05, 0.1, 0.25, 0.5, 1, 2, 5, 10))
FALLBACK = Counter("dependency_fallback_total", "가격 서비스 대체 응답 수", ["reason"])
pool = ConnectionPool(DSN, min_size=2, max_size=10, timeout=2, open=False, check=ConnectionPool.check_connection, kwargs={"connect_timeout": 2})
app = FastAPI()

@app.on_event("startup")
def startup(): pool.open(wait=False)

@app.get("/health")
def health(): return {"ok": True}

@app.get("/metrics")
def metrics(): return Response(generate_latest(), media_type=CONTENT_TYPE_LATEST)

@app.get("/items/{item_id}")
def item(item_id: int, request: Request, x_trace_id: str | None = Header(default=None)):
    trace = x_trace_id or new_trace_id(); t0 = time.perf_counter(); status = 200; err = None; db_ms = dep_ms = 0.0; fb = None
    try:
        if LEAK_KB: LEAK.append(b"x" * LEAK_KB * 1024)
        t = time.perf_counter()
        with pool.connection() as c:
            row = c.execute("SELECT name, base_price FROM items WHERE id=%s", (item_id,)).fetchone()
        db_ms = (time.perf_counter() - t) * 1000
        if not row: raise HTTPException(404, "없는 품목")
        t = time.perf_counter(); mult = 1.0
        try:
            r = httpx.get(f"{PRICING_URL}/multiplier/{item_id}", headers={"X-Trace-Id": trace}, timeout=PRICING_TIMEOUT); r.raise_for_status(); mult = r.json()["multiplier"]
        except Exception as e:
            if not PRICING_FALLBACK: raise
            fb = type(e).__name__; FALLBACK.labels(fb).inc()
        dep_ms = (time.perf_counter() - t) * 1000
        return {"id": item_id, "name": row[0], "price": float(row[1]) * mult, "degraded": fb is not None, "trace_id": trace}
    except HTTPException as e:
        status = e.status_code; err = e.detail; raise
    except Exception as e:
        status = 500; err = f"{type(e).__name__}: {str(e)[:120]}"
        raise HTTPException(500, "내부 오류")
    finally:
        dt = time.perf_counter() - t0
        REQ.labels("/items", str(status)).inc(); LAT.labels("/items").observe(dt)
        log("api", "error" if status >= 500 else "info", trace_id=trace, route="/items", status=status, latency_ms=round(dt * 1000, 1), db_ms=round(db_ms, 1), dep_ms=round(dep_ms, 1), fallback=fb, error=err)
