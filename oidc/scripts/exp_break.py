import sys, pathlib; sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
"""망가뜨리기: JWKS 엔드포인트 장애(캐시 만료 후 동작, stale-if-error 대안), 알 수 없는 kid 폭주. AI와 함께 작성한 코드다."""
import json, subprocess, time
import jwt, requests
from cryptography.hazmat.primitives.asymmetric import rsa
from cryptography.hazmat.primitives import serialization
import lib

def kc(cmd): subprocess.run(["docker", "compose", cmd, "keycloak"], cwd=lib.ROOT, capture_output=True, check=True)
def poll_during(tok, secs, interval=2.0):
    out = []; t0 = time.time()
    while time.time() - t0 < secs:
        s, ms, r = lib.call("GET", "/api/me", tok); out.append({"t": round(time.time() - t0, 1), "status": s, "ms": ms}); time.sleep(interval)
    return out
def summarize(seq):
    first_bad = next((x["t"] for x in seq if x["status"] != 200), None)
    return {"first_non_200_s": first_bad, "ok_count": sum(x["status"] == 200 for x in seq), "total": len(seq), "max_latency_ms": max(x["ms"] for x in seq), "statuses": sorted({x["status"] for x in seq})}

res = {}
lib.admin("PUT", "", json={"realm": "erp", "accessTokenLifespan": 900})
for name, stale in (("stale_if_error 끔", 0), ("stale_if_error 120초", 120000)):
    lib.stack(exposed=False, JWKS_TTL_MS=20000, JWKS_STALE_MS=stale, JWKS_MIN_REFETCH_MS=10000)
    tok = lib.token("alice")["access_token"]; assert lib.call("GET", "/api/me", tok)[0] == 200
    t_stop = time.time(); kc("stop")
    seq = poll_during(tok, 70)
    t_start = time.time(); kc("start")
    rec = []; t0 = time.time()
    while time.time() - t0 < 120:
        s, ms, r = lib.call("GET", "/api/me", tok); rec.append((round(time.time() - t0, 1), s))
        if s == 200 and time.time() - t0 > 1 and lib.wait_ready(f"{lib.KC}/realms/erp/.well-known/openid-configuration", 1): break
        time.sleep(2)
    first_ok = next((t for t, s in rec if s == 200), None)
    res[f"JWKS 장애 70초(Keycloak 중지), JWKS 캐시 TTL 20초, {name}"] = {**summarize(seq), "samples": seq[::5], "after_start_first_200_s": first_ok}
    assert lib.wait_ready(f"{lib.KC}/realms/erp/.well-known/openid-configuration", 120)
# 알 수 없는 kid 폭주: JWKS 재조회 횟수
lib.stack(exposed=False, JWKS_TTL_MS=300000)
atk = rsa.generate_private_key(public_exponent=65537, key_size=2048)
pem = atk.private_bytes(serialization.Encoding.PEM, serialization.PrivateFormat.PKCS8, serialization.NoEncryption())
def forged(i): now = int(time.time()); return jwt.encode({"iss": "http://localhost:8180/realms/erp", "aud": "erp-api", "sub": "x", "iat": now, "exp": now + 300}, pem, algorithm="RS256", headers={"kid": f"fake-{i}"})
flood = {}
for minr in (10000, 0):
    requests.post(lib.GW + "/internal/jwks/config", params={"minRefetch": minr}); requests.post(lib.GW + "/internal/jwks/clear")
    lib.call("GET", "/api/me", lib.token("alice")["access_token"])
    before = requests.get(lib.GW + "/internal/jwks").json()["refreshes"]; codes = []
    t0 = time.time()
    for i in range(200): codes.append(lib.call("GET", "/api/me", forged(i))[0])
    after = requests.get(lib.GW + "/internal/jwks").json()["refreshes"]
    flood[f"minRefetch={minr}ms"] = {"requests": 200, "all_401": set(codes) == {401}, "jwks_refetches_triggered": after - before, "elapsed_s": round(time.time() - t0, 2)}
res["가짜 kid 토큰 200개 폭주 시 JWKS 재조회 횟수"] = flood
lib.admin("PUT", "", json={"realm": "erp", "accessTokenLifespan": 60}); lib.stack(exposed=False)
(lib.ROOT / "results/break.json").write_text(json.dumps(res, ensure_ascii=False, indent=1)); print(json.dumps(res, ensure_ascii=False, indent=1))
