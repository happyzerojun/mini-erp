#!/usr/bin/env python3
"""간단한 부하 생성기(표준 라이브러리). 로그인 후 스레드 N개로 URL 목록을 돌린다.
사용: load.py --seconds 60 --threads 8 --mix mixed   (mix: mixed | get:<path>)
출력: 요청 수, 상태 코드별 건수, p50/p95/p99(ms), 처리량. --out 으로 JSON 저장."""
import argparse, json, os, random, threading, time, urllib.request, urllib.error

BASE = os.environ.get("BASE", "http://localhost:18480")
def env(path=os.path.join(os.path.dirname(__file__), "..", ".env.local")):
    d = {}
    for l in open(path):
        k, _, v = l.strip().partition("="); d[k] = v
    return d

def call(method, path, body=None, token=None, timeout=30):
    h = {"Content-Type": "application/json"}
    if token: h["Authorization"] = "Bearer " + token
    r = urllib.request.Request(BASE + path, method=method, data=json.dumps(body).encode() if body is not None else None, headers=h)
    t0 = time.perf_counter()
    try:
        with urllib.request.urlopen(r, timeout=timeout) as x:
            data = x.read(); return x.status, data, (time.perf_counter() - t0) * 1000, x.headers.get("X-Trace-Id")
    except urllib.error.HTTPError as e:
        return e.code, e.read(), (time.perf_counter() - t0) * 1000, e.headers.get("X-Trace-Id")
    except Exception:
        return 0, b"", (time.perf_counter() - t0) * 1000, None

def login():
    s, d, _, _ = call("POST", "/auth/login", {"username": "admin", "password": env()["ERP_ADMIN_PASSWORD"]})
    return json.loads(d)["accessToken"]

def pct(xs, p):
    xs = sorted(xs); return xs[min(len(xs) - 1, int(len(xs) * p / 100))] if xs else None

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--seconds", type=int, default=30); ap.add_argument("--threads", type=int, default=8)
    ap.add_argument("--mix", default="mixed"); ap.add_argument("--items", type=int, default=20); ap.add_argument("--out")
    ap.add_argument("--rate", type=float, default=0, help="스레드당 초당 요청 상한(0=무제한)")
    a = ap.parse_args()
    tok = login(); ids = []
    if a.mix == "mixed":
        run = str(int(time.time()))
        for i in range(a.items):
            _, d, _, _ = call("POST", "/api/items", {"code": f"L{run}-{i}", "name": f"부하품목{i}", "standardCost": 1000}, tok)
            iid = json.loads(d)["id"]; ids.append(iid)
            call("POST", "/api/stock/receipts", {"itemId": iid, "qty": 5000000, "unitCost": 1000}, tok)
    lat, codes, traces = [], {}, []
    lock = threading.Lock(); stop = time.time() + a.seconds
    def work():
        while time.time() < stop:
            if a.mix == "mixed":
                r = random.random(); iid = random.choice(ids)
                if r < 0.7: res = call("GET", f"/api/stocks/{iid}", token=tok)
                elif r < 0.9: res = call("POST", "/api/stock/shipments", {"itemId": iid, "qty": 1, "unitPrice": 2000, "strategy": "CONDITIONAL"}, tok)
                else: res = call("POST", "/api/stock/receipts", {"itemId": iid, "qty": 1, "unitCost": 1000}, tok)
            else:
                res = call("GET", a.mix[4:], token=tok, timeout=120)
            with lock:
                lat.append(res[2]); codes[res[0]] = codes.get(res[0], 0) + 1
                if res[0] >= 500 and len(traces) < 5: traces.append(res[3])
            if a.rate: time.sleep(1 / a.rate)
    ts = [threading.Thread(target=work) for _ in range(a.threads)]
    t0 = time.time(); [t.start() for t in ts]; [t.join() for t in ts]; el = time.time() - t0
    out = {"requests": len(lat), "seconds": round(el, 1), "rps": round(len(lat) / el, 1), "status": codes,
           "p50_ms": round(pct(lat, 50), 1), "p95_ms": round(pct(lat, 95), 1), "p99_ms": round(pct(lat, 99), 1), "sample_5xx_traceIds": traces}
    print(json.dumps(out, ensure_ascii=False))
    if a.out: json.dump(out, open(a.out, "w"), ensure_ascii=False, indent=1)
main()
