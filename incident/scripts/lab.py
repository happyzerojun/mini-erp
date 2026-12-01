"""실험 공통 도구: toxiproxy, Prometheus, sink, loadgen 타임라인. AI와 함께 작성한 코드다."""
import json, subprocess, time, urllib.request, pathlib

ROOT = pathlib.Path(__file__).resolve().parents[1]
TOXI, PROM, SINK = "http://127.0.0.1:8474", "http://127.0.0.1:9090", "http://127.0.0.1:9199"

def http(method, url, body=None):
    req = urllib.request.Request(url, method=method, data=json.dumps(body).encode() if body is not None else None, headers={"content-type": "application/json"})
    with urllib.request.urlopen(req, timeout=10) as r:
        t = r.read(); return json.loads(t) if t else {}

def setup_proxies():
    for name, listen, up in (("pg", "0.0.0.0:5433", "postgres:5432"), ("pricing", "0.0.0.0:8666", "pricing:8000")):
        try: http("DELETE", f"{TOXI}/proxies/{name}")
        except Exception: pass
        http("POST", f"{TOXI}/proxies", {"name": name, "listen": listen, "upstream": up, "enabled": True})

def proxy_enable(name, on): http("POST", f"{TOXI}/proxies/{name}", {"enabled": on})
def add_toxic(proxy, name, type_, attrs, toxicity=1.0): http("POST", f"{TOXI}/proxies/{proxy}/toxics", {"name": name, "type": type_, "stream": "downstream", "toxicity": toxicity, "attributes": attrs})
def del_toxic(proxy, name):
    try: http("DELETE", f"{TOXI}/proxies/{proxy}/toxics/{name}")
    except Exception: pass

def sh(*cmd, check=True): return subprocess.run(cmd, cwd=ROOT, check=check, capture_output=True, text=True).stdout

def prom(q):
    r = http("GET", f"{PROM}/api/v1/query?query={urllib.request.quote(q)}")["data"]["result"]
    return float(r[0]["value"][1]) if r else None

def alerts(since=0.0):
    p = ROOT / "data/alerts.jsonl"
    if not p.exists(): return []
    return [a for a in map(json.loads, p.read_text().splitlines() if p.read_text() else []) if a["recv_ts"] >= since]

def first_firing(name, since):
    for a in alerts(since):
        if a["alertname"] == name and a["status"] == "firing": return a["recv_ts"]
    return None

def timeline(since, until=None):
    p = ROOT / "data/loadgen.jsonl"; out = []
    for l in p.read_text().splitlines():
        try: d = json.loads(l)
        except Exception: continue
        if d["ts"] >= since and (until is None or d["ts"] <= until): out.append(d)
    return out

def healthy_since(after, window=10, thr=0.99):
    """after 이후, 직전 window 초의 성공률이 thr 이상이고 지연 초과가 5% 미만이 된 첫 시각."""
    tl = timeline(after - window)
    for i in range(len(tl)):
        w = [x for x in tl[max(0, i - window + 1):i + 1]]
        tot = sum(x["ok"] + x["fail"] for x in w)
        if len(w) >= window and tl[i]["ts"] >= after and tot and sum(x["ok"] for x in w) / tot >= thr and sum(x["slow"] for x in w) / tot < 0.05: return tl[i]["ts"]
    return None

def sink_reset(): http("POST", f"{SINK}/reset", {}); 
def wait_stable(seconds=30):
    """기준선: 최근 seconds 초 동안 성공률 100% 이고 활성 알림이 없다."""
    time.sleep(seconds)
