"""파일 해시 기반 모델 버전 관리. models/<해시>/ 가 한 버전이고 registry.json 이 current, previous 를 가리킨다. AI와 함께 작성한 코드다."""
import hashlib, json, pathlib

ROOT = pathlib.Path(__file__).resolve().parents[1] / "models"
REG = ROOT / "registry.json"
HASHED = ("lgbm.txt", "mlp.pt")


def file_hash(d):
    h = hashlib.sha256()
    for f in HASHED: h.update((pathlib.Path(d) / f).read_bytes())
    return h.hexdigest()[:12]

def verify(version):
    d = ROOT / version
    return d.is_dir() and file_hash(d) == version

def read():
    return json.loads(REG.read_text()) if REG.exists() else {"current": None, "previous": None, "history": []}

def _write(r): REG.write_text(json.dumps(r, indent=1))

def register(version):
    if not verify(version): raise ValueError(f"해시가 맞지 않거나 없는 버전: {version}")
    r = read()
    if r["current"] == version: return r
    r["previous"], r["current"] = r["current"], version
    r["history"].append({"event": "register", "version": version})
    _write(r); return r

def rollback():
    r = read()
    if not r["previous"] or not verify(r["previous"]): raise ValueError("되돌릴 정상 버전이 없다")
    r["current"], r["previous"] = r["previous"], r["current"]
    r["history"].append({"event": "rollback", "to": r["current"]})
    _write(r); return r
