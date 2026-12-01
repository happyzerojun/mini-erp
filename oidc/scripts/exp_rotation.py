import sys, pathlib; sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
"""키 로테이션 실험: 새 키 발급 직후, 옛 키 삭제 직후 검증기의 동작. AI와 함께 작성한 코드다."""
import json, time
import requests
import lib

PROV = "org.keycloak.keys.KeyProvider"
def realm_id(): return lib.admin("GET", "").json()["id"]
def add_key(name, prio):
    r = lib.admin("POST", "/components", json={"name": name, "providerId": "rsa-generated", "providerType": PROV, "parentId": realm_id(), "config": {"priority": [str(prio)], "enabled": ["true"], "active": ["true"], "keySize": ["2048"]}})
    assert r.status_code == 201, r.text; return r.headers["Location"].rsplit("/", 1)[1]
def del_key(cid): assert lib.admin("DELETE", f"/components/{cid}").status_code == 204
def kids(): return [k["kid"][:8] for k in requests.get(f"{lib.KC}/realms/erp/protocol/openid-connect/certs").json()["keys"] if k.get("use") == "sig"]
def default_key_id():
    return [c["id"] for c in lib.admin("GET", f"/components?type={PROV}").json() if c["providerId"] == "rsa-generated" and c["name"] == "rsa-generated"][0]
def poll(token, interval, timeout, base=lib.GW):
    out = []; t0 = time.time()
    while time.time() - t0 < timeout:
        s = lib.call("GET", "/api/me", token, base=base)[0]; out.append((round(time.time() - t0, 1), s))
        if s == 200: break
        time.sleep(interval)
    return out

def clear_all():
    for b in (lib.GW, lib.RS): requests.post(b + "/internal/jwks/clear")
lib.admin("PUT", "", json={"realm": "erp", "accessTokenLifespan": 600})
res = {}
lib.stack(exposed=True, JWKS_TTL_MS=300000, JWKS_MIN_REFETCH_MS=10000)
res["initial_kids"] = kids()
# 1~4: 새 키 발급 직후(최소 재조회 간격 10초)
clear_all(); T1 = lib.token("alice")["access_token"]; assert lib.call("GET", "/api/me", T1)[0] == 200 and lib.call("GET", "/api/me", T1, base=lib.RS)[0] == 200
p2 = add_key("rotated-2", 200); time.sleep(0.5)
T2 = lib.token("alice")["access_token"]; res["new_token_kid_differs"] = lib.parts(T1)[0]["kid"] != lib.parts(T2)[0]["kid"]
res["jwks_kids_after_adding_new_key"] = kids()
res["min_refetch_10s: 새 키 토큰 첫 요청부터 성공까지(초, 게이트웨이)"] = poll(T2, 1, 30)
res["min_refetch_10s: 옛 키 토큰(T1) 상태(게이트웨이)"] = lib.call("GET", "/api/me", T1)[0]
# 5: 옛 키 삭제 후에도 캐시가 있으면 통과하는 시간
del_key(default_key_id()); time.sleep(0.5)
res["jwks_kids_after_deleting_old_key"] = kids()
res["old_key_deleted: 삭제 직후 T1 상태(캐시 5분)"] = lib.call("GET", "/api/me", T1)[0]
for b in (lib.GW, lib.RS): requests.post(b + "/internal/jwks/config", params={"ttl": 15000})
t_del = time.time(); seq = []
while time.time() - t_del < 45:
    s = lib.call("GET", "/api/me", T1)[0]; seq.append((round(time.time() - t_del, 1), s))
    if s == 401: break
    time.sleep(1)
res["old_key_deleted_cache_ttl_15s: T1 이 거부되기까지(삭제 후 초, 캐시 시점에 따라 달라짐)"] = seq[-3:]
# 6: 최소 재조회 간격을 1초로 낮추면
for b in (lib.GW, lib.RS): requests.post(b + "/internal/jwks/config", params={"ttl": 300000, "minRefetch": 1000})
clear_all(); T2b = lib.token("alice")["access_token"]; lib.call("GET", "/api/me", T2b)
p3 = add_key("rotated-3", 300); time.sleep(0.3)
T3 = lib.token("alice")["access_token"]
res["min_refetch_1s: 새 키 토큰 첫 요청부터 성공까지(초, 게이트웨이)"] = poll(T3, 0.5, 20)
del_key(p3); del_key(p2); add_key("rsa-generated", 100)     # 서명 키가 없으면 토큰을 발급할 수 없으므로 기본 키를 다시 만든다
lib.admin("PUT", "", json={"realm": "erp", "accessTokenLifespan": 60})
res["kids_end"] = kids()
(lib.ROOT / "results/rotation.json").write_text(json.dumps(res, ensure_ascii=False, indent=1)); print(json.dumps(res, ensure_ascii=False, indent=1))
