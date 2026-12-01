import sys, pathlib; sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
"""거부 실험: 게이트웨이(8080)와 리소스 서버(8081, 우회 실험용으로 연 상태)에 같은 요청을 보내 상태코드를 확인한다. AI와 함께 작성한 코드다."""
import base64, json, time
import jwt, requests
from cryptography.hazmat.primitives.asymmetric import rsa
from cryptography.hazmat.primitives import serialization
import lib

lib.stack(exposed=True)
A, B, C = lib.token("alice")["access_token"], lib.token("bob")["access_token"], lib.token("carol")["access_token"]
OTHER = lib.token("alice", client="other-app")["access_token"]
t_expiring = lib.token("alice")["access_token"]; t_issue = time.time()
_, claims, _ = lib.parts(A); hdr, _, _ = lib.parts(A)

def flip_sig(t): h, p, s = t.split("."); return f"{h}.{p}.{s[:-4]}{'A' if s[-4] != 'A' else 'B'}{s[-3:]}"
def swap_roles(t, roles):
    h, p, s = lib.parts(t)[0], lib.parts(t)[1], t.split(".")[2]; p = {**p, "realm_access": {"roles": roles}}; return f"{lib.b64(h)}.{lib.b64(p)}.{s}"
def alg_none(t): h, p, _ = lib.parts(t); return f"{lib.b64({**h, 'alg': 'none'})}.{lib.b64(p)}."
jwks = requests.get(f"{lib.KC}/realms/erp/protocol/openid-connect/certs").json()["keys"][0]
def hs256_confusion(t):
    secret = json.dumps(jwks).encode()   # 공개 키 자료를 HMAC 비밀로 쓰는 알고리즘 혼동 공격
    import hmac, hashlib
    h, p, _ = lib.parts(t); signing = f"{lib.b64({'alg': 'HS256', 'typ': 'JWT', 'kid': h['kid']})}.{lib.b64(p)}"
    return signing + "." + lib.b64(hmac.new(secret, signing.encode(), hashlib.sha256).digest())
atk = rsa.generate_private_key(public_exponent=65537, key_size=2048)
atk_pem = atk.private_bytes(serialization.Encoding.PEM, serialization.PrivateFormat.PKCS8, serialization.NoEncryption())
def attacker(iss, kid=None, aud="erp-api", exp=300, **extra):
    now = int(time.time()); p = {"iss": iss, "aud": aud, "sub": "attacker", "iat": now, "exp": now + exp, "realm_access": {"roles": ["ADMIN"]}, **extra}
    return jwt.encode(p, atk_pem, algorithm="RS256", headers={"kid": kid or hdr["kid"]})
ISS = claims["iss"]

CASES = [  # (이름, 토큰, 메서드, 경로, 기대 상태)
    ("토큰 없음", None, "GET", "/api/stocks", 401),
    ("정상 VIEWER 조회", C, "GET", "/api/stocks", 200),
    ("VIEWER 가 재고 조정(역할 부족)", C, "POST", "/api/stocks/ITM-1/adjust?delta=1", 403),
    ("STOCK_MANAGER 재고 조정", B, "POST", "/api/stocks/ITM-1/adjust?delta=1", 200),
    ("STOCK_MANAGER 가 삭제(역할 부족)", B, "DELETE", "/api/stocks/ITM-2", 403),
    ("ADMIN 삭제", A, "DELETE", "/api/stocks/ITM-NONE", 200),
    ("서명 변조(마지막 글자 수정)", flip_sig(C), "GET", "/api/stocks", 401),
    ("페이로드 변조(VIEWER→ADMIN, 서명 유지)", swap_roles(C, ["ADMIN"]), "DELETE", "/api/stocks/ITM-2", 401),
    ("alg none", alg_none(A), "GET", "/api/stocks", 401),
    ("HS256 알고리즘 혼동(공개키 자료를 비밀로)", hs256_confusion(A), "GET", "/api/stocks", 401),
    ("다른 audience(other-app 토큰)", OTHER, "GET", "/api/stocks", 401),
    ("다른 issuer(공격자 키, issuer 위조)", attacker("http://evil.example/realms/erp"), "GET", "/api/stocks", 401),
    ("올바른 issuer + 공격자 키 + 같은 kid", attacker(ISS), "DELETE", "/api/stocks/ITM-2", 401),
    ("올바른 issuer + 공격자 키 + 모르는 kid", attacker(ISS, kid="unknown-kid"), "DELETE", "/api/stocks/ITM-2", 401),
    ("Bearer 문자열이 JWT 아님", "not.a.jwt", "GET", "/api/stocks", 401),
]
rows = []
for name, tok, m, path, want in CASES:
    row = {"case": name, "expected": want}
    for label, base in (("gateway", lib.GW), ("resource_direct", lib.RS)):
        s, ms, r = lib.call(m, path, tok, base=base); row[label] = s
    row["pass"] = row["gateway"] == want and row["resource_direct"] == want
    rows.append(row)
# 만료 토큰: 발급 뒤 수명(60초)+허용 오차(5초)가 지나도록 기다린다
wait = max(0, 70 - (time.time() - t_issue)); time.sleep(wait)
row = {"case": "만료된 토큰(발급 후 70초)", "expected": 401}
for label, base in (("gateway", lib.GW), ("resource_direct", lib.RS)): row[label] = lib.call("GET", "/api/stocks", t_expiring, base=base)[0]
row["pass"] = row["gateway"] == 401 and row["resource_direct"] == 401; rows.append(row)
# 방금 쓴 정상 토큰은 같은 시점에 아직 유효한지(대조군)
# 헤더 위조: carol 토큰 + 위조 헤더
fresh_c = lib.token("carol")["access_token"]
s, ms, r = lib.call("GET", "/api/me", fresh_c, headers={"X-User-Roles": "ADMIN", "X-User-Id": "root", "X-User-Dept": "finance"})
forge_gw = {"status": s, "body": r.json()}
res = {"cases": rows, "all_pass": all(x["pass"] for x in rows), "auth_failure_cases": len([x for x in rows if x["expected"] in (401, 403)]),
       "auth_failure_passed_through": len([x for x in rows if x["expected"] in (401, 403) and (x["gateway"] == 200 or x["resource_direct"] == 200)]), "header_forgery_via_gateway_strip_on": forge_gw}
pathlib.Path(lib.ROOT / "results/matrix.json").write_text(json.dumps(res, ensure_ascii=False, indent=1))
print(json.dumps({k: v for k, v in res.items() if k != "cases"}, ensure_ascii=False, indent=1))
for x in rows: print(("OK  " if x["pass"] else "FAIL"), x["case"], x["expected"], x["gateway"], x["resource_direct"])
