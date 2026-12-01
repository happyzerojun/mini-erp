import sys, pathlib; sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
"""게이트웨이 우회 직접 호출과 헤더 위조. AI와 함께 작성한 코드다."""
import json, requests
import lib

out = {}
def direct(method, path, headers=None):
    try: return requests.request(method, lib.RS + path, headers=headers or {}, timeout=3).status_code
    except requests.exceptions.ConnectionError: return "연결 거부(포트가 열려 있지 않음)"
    except requests.exceptions.Timeout: return "시간 초과"
FORGED = {"X-User-Id": "root", "X-User-Roles": "ADMIN"}

# 1) 격리된 배치(backend 내부망, 호스트에 8081 미공개) + 하위 서비스가 헤더만 믿는 모드
lib.stack(exposed=False, AUTH_MODE="header-trust")
carol = lib.token("carol")["access_token"]; alice = lib.token("alice")["access_token"]
out["격리 배치, header-trust: 호스트에서 8081 직접 호출(위조 헤더)"] = direct("DELETE", "/api/stocks/ITM-NONE", FORGED)
out["격리 배치, header-trust: 게이트웨이 경유, VIEWER 토큰 + 위조 헤더(ADMIN) 삭제"] = lib.call("DELETE", "/api/stocks/ITM-NONE", carol, headers=FORGED)[0]
out["격리 배치, header-trust: 게이트웨이 경유, ADMIN 토큰 삭제"] = lib.call("DELETE", "/api/stocks/ITM-NONE", alice)[0]
out["격리 배치, header-trust: 게이트웨이 경유, 토큰 없이 위조 헤더만"] = lib.call("DELETE", "/api/stocks/ITM-NONE", None, headers=FORGED)[0]

# 2) 격리 없음 + header-trust: 우회가 통한다
lib.stack(exposed=True, AUTH_MODE="header-trust")
out["격리 없음, header-trust: 8081 직접, 위조 헤더로 삭제"] = direct("DELETE", "/api/stocks/ITM-NONE", FORGED)
out["격리 없음, header-trust: 8081 직접, 헤더 없음"] = direct("DELETE", "/api/stocks/ITM-NONE")

# 3) 격리 없음 + jwt 모드(각 서비스가 직접 검증): 우회해도 막힌다
lib.stack(exposed=True, AUTH_MODE="jwt")
out["격리 없음, jwt 검증: 8081 직접, 위조 헤더만"] = direct("DELETE", "/api/stocks/ITM-NONE", FORGED)
carol = lib.token("carol")["access_token"]
out["격리 없음, jwt 검증: 8081 직접, VIEWER 토큰으로 삭제(역할 부족)"] = requests.delete(lib.RS + "/api/stocks/ITM-NONE", headers={"Authorization": f"Bearer {carol}"}).status_code

# 4) 외부 유입 X-User-* 제거 on/off (게이트웨이를 거친 하위 서비스가 받은 헤더)
for strip in (True, False):
    lib.stack(exposed=True, STRIP_USER_HEADERS=str(strip).lower())
    carol = lib.token("carol")["access_token"]
    s, ms, r = lib.call("GET", "/api/me", carol, headers={"X-User-Dept": "finance", "X-User-Role-Override": "ADMIN", "X-User-Id": "root"})
    out[f"외부 X-User-* 제거 {'켬' if strip else '끔'}: 하위 서비스가 받은 X-User-* 헤더"] = r.json()["userHeaders"]
lib.stack(exposed=False)
(lib.ROOT / "results/bypass.json").write_text(json.dumps(out, ensure_ascii=False, indent=1)); print(json.dumps(out, ensure_ascii=False, indent=1))
