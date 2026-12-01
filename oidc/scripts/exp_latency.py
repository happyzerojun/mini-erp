import sys, pathlib; sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
"""토큰 검증 오버헤드(JWKS 캐시 적중·미스)와 게이트웨이 추가 지연, 속도 제한. AI와 함께 작성한 코드다."""
import json, statistics, time
import requests
import lib

def pct(xs, p): xs = sorted(xs); return round(xs[min(len(xs) - 1, int(len(xs) * p))], 2)
def summ(xs): return {"n": len(xs), "p50_ms": pct(xs, .5), "p95_ms": pct(xs, .95), "p99_ms": pct(xs, .99)}

lib.admin("PUT", "", json={"realm": "erp", "accessTokenLifespan": 600})
lib.stack(exposed=True, RATE_CAPACITY=1000000, RATE_PER_SECOND=1000000)
tok = lib.token("alice", scope="openid")["access_token"]; H = {"Authorization": f"Bearer {tok}"}
s = requests.Session()
def t(url, headers=None, method="GET"):
    a = time.perf_counter(); r = s.request(method, url, headers=headers, timeout=10); return (time.perf_counter() - a) * 1000, r.status_code
for _ in range(200): t(lib.RS + "/api/me", H); t(lib.GW + "/api/me", H); t(lib.RS + "/actuator/health")
N = 1500; direct, gw, nohdr = [], [], []
for _ in range(N):
    ms, st = t(lib.RS + "/actuator/health"); nohdr.append(ms)
    ms, st = t(lib.RS + "/api/me", H); assert st == 200; direct.append(ms)
    ms, st = t(lib.GW + "/api/me", H); assert st == 200; gw.append(ms)
res = {"requests_each": N, "resource_health_no_auth": summ(nohdr), "resource_api_me_jwks_hit": summ(direct), "gateway_api_me_jwks_hit": summ(gw),
       "token_validation_overhead_p50_ms": round(pct(direct, .5) - pct(nohdr, .5), 2), "gateway_added_p50_ms": round(pct(gw, .5) - pct(direct, .5), 2), "gateway_added_p95_ms": round(pct(gw, .95) - pct(direct, .95), 2)}
# JWKS 미스: 캐시를 비우고 첫 요청
miss = {"resource": [], "gateway": [], "resource_jwks_fetch_ms": [], "gateway_jwks_fetch_ms": []}
for _ in range(40):
    requests.post(lib.RS + "/internal/jwks/clear"); ms, st = t(lib.RS + "/api/me", H); assert st == 200; miss["resource"].append(ms); miss["resource_jwks_fetch_ms"].append(requests.get(lib.RS + "/internal/jwks").json()["lastFetchMs"])
    requests.post(lib.GW + "/internal/jwks/clear"); ms, st = t(lib.GW + "/api/me", H); assert st == 200; miss["gateway"].append(ms); miss["gateway_jwks_fetch_ms"].append(requests.get(lib.GW + "/internal/jwks").json()["lastFetchMs"])
    time.sleep(0.05)
res["resource_jwks_miss"] = summ(miss["resource"]); res["gateway_jwks_miss"] = summ(miss["gateway"])
res["jwks_fetch_only_ms_resource"] = summ(miss["resource_jwks_fetch_ms"]); res["jwks_fetch_only_ms_gateway"] = summ(miss["gateway_jwks_fetch_ms"])
# 즉시 폐기를 위한 IdP 조회 비용: userinfo 호출
ui = []
for _ in range(200):
    a = time.perf_counter(); r = s.get(f"{lib.KC}/realms/erp/protocol/openid-connect/userinfo", headers=H, timeout=10); assert r.status_code == 200; ui.append((time.perf_counter() - a) * 1000)
res["idp_userinfo_call"] = summ(ui)
# 속도 제한
lib.stack(exposed=True, RATE_CAPACITY=30, RATE_PER_SECOND=30)
tok = lib.token("alice")["access_token"]; H = {"Authorization": f"Bearer {tok}"}; codes = []
t0 = time.time()
for _ in range(200): codes.append(requests.get(lib.GW + "/api/me", headers=H, timeout=5).status_code)
el = time.time() - t0
res["rate_limit"] = {"capacity": 30, "refill_per_s": 30, "requests": 200, "elapsed_s": round(el, 2), "ok_200": codes.count(200), "too_many_429": codes.count(429), "offered_rps": round(200 / el)}
lib.admin("PUT", "", json={"realm": "erp", "accessTokenLifespan": 60}); lib.stack(exposed=False)
(lib.ROOT / "results/latency.json").write_text(json.dumps(res, ensure_ascii=False, indent=1)); print(json.dumps(res, ensure_ascii=False, indent=1))
