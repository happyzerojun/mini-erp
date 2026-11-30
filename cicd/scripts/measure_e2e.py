#!/usr/bin/env python3
"""소스 커밋 푸시부터 새 파드 Ready 까지의 구간별 시간을 잰다. 사용: measure_e2e.py <label>
1) application.yml 의 info.app.release 를 바꿔 커밋·푸시(Gitea)  2) Jenkins 빌드, 매니페스트 커밋, ArgoCD 동기화, 파드 Ready 를 1초 간격으로 관찰
3) /actuator/info 로 새 코드가 실제로 떴는지 확인. 모든 시각은 초 단위(쿠버네티스·Gitea 타임스탬프의 해상도)다."""
import base64, datetime as dt, json, os, subprocess, sys, time, urllib.request

ROOT = os.path.join(os.path.dirname(__file__), "..", "..")
label = sys.argv[1]
env = dict(l.strip().split("=", 1) for l in open(os.path.join(ROOT, "cicd", ".env.local")) if "=" in l)
GU, GP, JP = "ci-bot", env["GITEA_PASSWORD"], env["JENKINS_ADMIN_PASSWORD"]

def sh(*a, **k): return subprocess.run(a, capture_output=True, text=True, cwd=ROOT, **k).stdout.strip()
def http(url, user=None, pw=None):
    r = urllib.request.Request(url)
    if user: r.add_header("Authorization", "Basic " + base64.b64encode(f"{user}:{pw}".encode()).decode())
    try: return json.loads(urllib.request.urlopen(r, timeout=10).read())
    except Exception: return None
def ts(s): return dt.datetime.fromisoformat(s.replace("Z", "+00:00")).timestamp()

# 이전 배포가 끝나고(Jenkins 유휴, ArgoCD Synced+Healthy) CI 의 태그 커밋을 받아 둔 뒤에 시작한다
for _ in range(120):
    j = http("http://localhost:18080/job/mini-erp/lastBuild/api/json?tree=building", "admin", JP)
    a = json.loads(subprocess.run(["kubectl", "-n", "argocd", "get", "application", "mini-erp", "-o", "json"], capture_output=True, text=True).stdout)
    if j and not j["building"] and a["status"]["sync"]["status"] == "Synced" and a["status"]["health"]["status"] == "Healthy": break
    time.sleep(2)
time.sleep(10)
sh("git", "pull", "-q", "--rebase", "gitea", "feat/cicd")
yml = os.path.join(ROOT, "src/main/resources/application.yml")
txt = open(yml).read()
import re
txt = re.sub(r"info\.app\.release: \S+", f"info.app.release: {label}", txt); open(yml, "w").write(txt)
sh("git", "add", "-A"); sh("git", "commit", "-qm", f"chore: release {label}")
sha = sh("git", "rev-parse", "HEAD"); tag = sha[:8]
t_commit = int(sh("git", "log", "-1", "--pretty=%ct"))
rc = subprocess.run(["git", "push", "-q", "gitea", "feat/cicd"], cwd=ROOT).returncode; t0 = time.time()
if rc: sys.exit("push 거절: 측정 무효")
print(f"push {tag} at {t0:.0f}", flush=True)

res = {"label": label, "src_sha": tag, "t_commit": t_commit, "t_push": round(t0, 1)}
deadline = t0 + 900
while time.time() < deadline:
    time.sleep(1)
    if "jenkins_start" not in res:
        j = http("http://localhost:18080/job/mini-erp/lastBuild/api/json?tree=number,timestamp,duration,building,result,actions[lastBuiltRevision[SHA1]]", "admin", JP)
        if j and j["timestamp"] / 1000 >= t0 - 2: res["jenkins_start"] = j["timestamp"] / 1000; res["jenkins_build"] = j["number"]
    if "jenkins_start" in res and "jenkins_end" not in res:
        j = http(f"http://localhost:18080/job/mini-erp/{res['jenkins_build']}/api/json?tree=building,result,duration,timestamp", "admin", JP)
        if j and not j["building"]: res["jenkins_end"] = (j["timestamp"] + j["duration"]) / 1000; res["jenkins_result"] = j["result"]
    if "manifest_commit" not in res:
        c = http("http://localhost:13000/api/v1/repos/ci-bot/mini-erp/commits?sha=feat/cicd&limit=1", GU, GP)
        if c and c[0]["commit"]["author"]["name"] == "ci-bot" and tag in c[0]["commit"]["message"]:
            res["manifest_commit"] = ts(c[0]["commit"]["committer"]["date"]); res["manifest_sha"] = c[0]["sha"][:8]
    pods = json.loads(subprocess.run(["kubectl", "-n", "erp", "get", "pods", "-l", "app=mini-erp", "-o", "json"], capture_output=True, text=True).stdout or "{}").get("items", [])
    for p in pods:
        if p["spec"]["containers"][0]["image"].endswith(":" + tag):
            res.setdefault("pod_created", ts(p["metadata"]["creationTimestamp"]))
            for c in p.get("status", {}).get("conditions", []):
                if c["type"] == "Ready" and c["status"] == "True": res["pod_ready"] = ts(c["lastTransitionTime"])
    if "pod_ready" in res: break
if "pod_ready" not in res: res["error"] = "timeout"
else:
    time.sleep(2)
    info = http("http://localhost:18091/actuator/info")
    res["actuator_info_release"] = (info or {}).get("app", {}).get("release")
    a = json.loads(subprocess.run(["kubectl", "-n", "argocd", "get", "application", "mini-erp", "-o", "json"], capture_output=True, text=True).stdout)
    op = a["status"].get("operationState", {}); res["argocd_op_started"] = ts(op["startedAt"]) if op.get("startedAt") else None
    res["argocd_synced_revision"] = a["status"]["sync"]["revision"][:8]
    r = lambda k: round(res[k] - t0, 1) if res.get(k) else None
    res["seconds_since_push"] = {k: r(k) for k in ("jenkins_start", "jenkins_end", "manifest_commit", "argocd_op_started", "pod_created", "pod_ready")}
    res["segments_s"] = {
        "push_to_jenkins_start": r("jenkins_start"), "pipeline_run": round(res["jenkins_end"] - res["jenkins_start"], 1),
        "manifest_commit_to_pod_created": round(res["pod_created"] - res["manifest_commit"], 1),
        "pod_created_to_ready": round(res["pod_ready"] - res["pod_created"], 1),
        "src_push_to_ready_total": r("pod_ready"),
        "manifest_commit_to_ready": round(res["pod_ready"] - res["manifest_commit"], 1)}
json.dump(res, open(os.path.join(ROOT, "results", "cicd", f"e2e_{label}.json"), "w"), ensure_ascii=False, indent=1)
print(json.dumps(res, ensure_ascii=False, indent=1))
