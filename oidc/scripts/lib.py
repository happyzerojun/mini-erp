"""실험 공통 도구. AI와 함께 작성한 코드다. 로컬 Keycloak 전용."""
import base64, json, pathlib, time
import requests

ROOT = pathlib.Path(__file__).resolve().parents[1]
KC = "http://localhost:8180"; REALM = "erp"; GW = "http://localhost:8080"; RS = "http://localhost:8081"
ENV = dict(l.split("=", 1) for l in (ROOT / ".env").read_text().splitlines() if "=" in l and not l.startswith("#"))
TOKEN_URL = f"{KC}/realms/{REALM}/protocol/openid-connect/token"

def token(user, client="erp-web", **extra):
    r = requests.post(TOKEN_URL, data={"grant_type": "password", "client_id": client, "username": user, "password": ENV["LAB_USER_PASSWORD"], **extra}, timeout=10)
    r.raise_for_status(); return r.json()

def refresh(rt, client="erp-web"):
    return requests.post(TOKEN_URL, data={"grant_type": "refresh_token", "client_id": client, "refresh_token": rt}, timeout=10)

def admin_token():
    r = requests.post(f"{KC}/realms/master/protocol/openid-connect/token", data={"grant_type": "password", "client_id": "admin-cli", "username": ENV["KC_BOOTSTRAP_ADMIN_USERNAME"], "password": ENV["KC_BOOTSTRAP_ADMIN_PASSWORD"]}, timeout=10)
    r.raise_for_status(); return r.json()["access_token"]

def admin(method, path, **kw):
    return requests.request(method, f"{KC}/admin/realms/{REALM}{path}", headers={"Authorization": f"Bearer {admin_token()}"}, timeout=15, **kw)

def b64(d): return base64.urlsafe_b64encode(d if isinstance(d, bytes) else json.dumps(d, separators=(",", ":")).encode()).rstrip(b"=").decode()
def parts(t): h, p, s = t.split("."); return json.loads(base64.urlsafe_b64decode(h + "==")), json.loads(base64.urlsafe_b64decode(p + "==")), s

def call(method, path, tok=None, base=GW, headers=None, **kw):
    h = dict(headers or {})
    if tok: h["Authorization"] = f"Bearer {tok}"
    t = time.perf_counter(); r = requests.request(method, base + path, headers=h, timeout=15, **kw)
    return r.status_code, round((time.perf_counter() - t) * 1000, 1), r

def wait_ready(url, secs=180):
    end = time.time() + secs
    while time.time() < end:
        try:
            if requests.get(url, timeout=3).status_code < 500: return True
        except Exception: time.sleep(2)
    return False

import os, subprocess
def stack(exposed=False, **env):
    """resource, gateway 를 설정을 바꿔 다시 띄운다. exposed=True 면 resource 를 호스트(8081)에 연다."""
    files = ["-f", "docker-compose.yml"] + (["-f", "docker-compose.exposed.yml"] if exposed else [])
    e = {**os.environ, **{k: str(v) for k, v in env.items()}}
    subprocess.run(["docker", "compose", *files, "up", "-d", "--build", "--force-recreate", "resource", "gateway"], cwd=ROOT, env=e, check=True, capture_output=True)
    assert wait_ready(f"{GW}/actuator/health", 90), "gateway 가 올라오지 않았다"
    if exposed: assert wait_ready(f"{RS}/actuator/health", 90), "resource 가 올라오지 않았다"
