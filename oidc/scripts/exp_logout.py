import sys, pathlib; sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
"""로그아웃(토큰 폐기), 짧은 만료, refresh 토큰의 트레이드오프. AI와 함께 작성한 코드다."""
import json, time
import requests
import lib

LOGOUT = f"{lib.KC}/realms/erp/protocol/openid-connect/logout"; UI = f"{lib.KC}/realms/erp/protocol/openid-connect/userinfo"
res = {}
lib.stack(exposed=False)
tk = lib.token("alice", scope="openid"); at, rt = tk["access_token"], tk["refresh_token"]
res["before_logout"] = {"gateway": lib.call("GET", "/api/me", at)[0], "userinfo": requests.get(UI, headers={"Authorization": f"Bearer {at}"}).status_code}
t_issue = time.time()
r = requests.post(LOGOUT, data={"client_id": "erp-web", "refresh_token": rt}); t_logout = time.time()
res["logout_status"] = r.status_code
res["after_logout_immediately"] = {"gateway(로컬 JWT 검증)": lib.call("GET", "/api/me", at)[0], "userinfo(IdP 조회)": requests.get(UI, headers={"Authorization": f"Bearer {at}"}).status_code,
                                   "refresh_with_old_refresh_token": refresh_status if (refresh_status := lib.refresh(rt).status_code) else None}
seq = []
while time.time() - t_issue < 80:
    s = lib.call("GET", "/api/me", at)[0]; seq.append((round(time.time() - t_logout, 1), s))
    if s == 401: break
    time.sleep(2)
res["logout 뒤 게이트웨이가 액세스 토큰을 거부하기까지(초). 액세스 토큰 수명 60초"] = {"first_401_after_logout_s": seq[-1][0] if seq[-1][1] == 401 else None, "token_age_at_first_401_s": round(time.time() - t_issue, 1), "samples": seq[::3] + seq[-1:]}
# refresh 토큰 재사용(리플레이)
tk = lib.token("bob", scope="openid"); rt1 = tk["refresh_token"]
r2 = lib.refresh(rt1); ok_first = r2.status_code; rt2 = r2.json().get("refresh_token")
res["refresh_reuse_default(Revoke Refresh Token=off)"] = {"first_use": ok_first, "reuse_old_token": lib.refresh(rt1).status_code}
lib.admin("PUT", "", json={"realm": "erp", "revokeRefreshToken": True})
tk = lib.token("bob", scope="openid"); rt1 = tk["refresh_token"]
a = lib.refresh(rt1).status_code; b = lib.refresh(rt1)
res["refresh_reuse_rotation(Revoke Refresh Token=on)"] = {"first_use": a, "reuse_old_token": b.status_code, "error": b.json().get("error_description")}
lib.admin("PUT", "", json={"realm": "erp", "revokeRefreshToken": False})
# refresh 호출 비용
ts = []; tk = lib.token("carol", scope="openid"); rt = tk["refresh_token"]
for _ in range(60):
    a = time.perf_counter(); r = lib.refresh(rt); assert r.status_code == 200; ts.append((time.perf_counter() - a) * 1000); rt = r.json()["refresh_token"]
ts.sort(); res["refresh_call_ms"] = {"n": 60, "p50": round(ts[30], 1), "p95": round(ts[57], 1)}
res["수명별 노출 창과 갱신 횟수(사용자 1명, 활동 중 1시간)"] = {f"{L}초": {"로그아웃 뒤 최대 유효 시간(초)": L, "시간당 갱신 호출": round(3600 / L, 1)} for L in (60, 300, 900, 1800)}
(lib.ROOT / "results/logout.json").write_text(json.dumps(res, ensure_ascii=False, indent=1)); print(json.dumps(res, ensure_ascii=False, indent=1))
