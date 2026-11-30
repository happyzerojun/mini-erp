#!/usr/bin/env python3
"""망가뜨리기 2: CI 가 잘못된 이미지 태그를 매니페스트에 커밋한 상황. 서비스가 끊기는지, git revert 로 얼마나 빨리 돌아오는지 잰다.
(작성자를 ci-bot 으로 둔 것은 이 시험의 커밋이 파이프라인을 다시 깨워 태그를 덮어쓰지 않게 하려는 것이다.)"""
import json, os, re, subprocess, threading, time, urllib.request, datetime as dt
ROOT = os.path.join(os.path.dirname(__file__), "..", "..")
def sh(*a, check=True): 
    r = subprocess.run(a, capture_output=True, text=True, cwd=ROOT); return r.stdout.strip()
def kj(*a): return json.loads(subprocess.run(["kubectl", *a, "-o", "json"], capture_output=True, text=True).stdout or "{}")
def ts(s): return dt.datetime.fromisoformat(s.replace("Z", "+00:00")).timestamp()
KUS = "gitops/apps/mini-erp/kustomization.yaml"
log = []
def say(m): t = time.time(); log.append((t, m)); print(f"{time.strftime('%H:%M:%S', time.localtime(t))} {m}", flush=True)

# 가용성 탐침: 0.5초마다 앱 readiness 를 호출해 성공/실패를 센다
probe = {"ok": 0, "fail": 0, "first_fail": None}; stop = threading.Event()
def prober():
    while not stop.is_set():
        try:
            urllib.request.urlopen("http://localhost:18091/actuator/health/readiness", timeout=2).read(); probe["ok"] += 1
        except Exception:
            probe["fail"] += 1; probe["first_fail"] = probe["first_fail"] or time.time()
        time.sleep(0.5)

def current_tag(): return re.search(r"newTag: (\S+)", open(os.path.join(ROOT, KUS)).read()).group(1)
env = dict(l.strip().split("=", 1) for l in open(os.path.join(ROOT, "cicd", ".env.local")) if "=" in l)
import base64
def jenkins_building():
    r = urllib.request.Request("http://localhost:18080/job/mini-erp/lastBuild/api/json?tree=building")
    r.add_header("Authorization", "Basic " + base64.b64encode(f"admin:{env['JENKINS_ADMIN_PASSWORD']}".encode()).decode())
    return json.loads(urllib.request.urlopen(r, timeout=10).read())["building"]
def wait_idle():
    for _ in range(150):
        a = kj("-n", "argocd", "get", "application", "mini-erp")
        if not jenkins_building() and a["status"]["sync"]["status"] == "Synced" and a["status"]["health"]["status"] == "Healthy": return
        time.sleep(2)
def push():
    rc = subprocess.run(["git", "push", "-q", "gitea", "feat/cicd"], cwd=ROOT).returncode
    if rc: raise SystemExit("push 거절: 시험 무효")
wait_idle(); time.sleep(10)
sh("git", "pull", "-q", "--rebase", "gitea", "feat/cicd")
good = current_tag(); say(f"정상 태그 {good}")
threading.Thread(target=prober, daemon=True).start()
BOT = ["-c", "user.name=ci-bot", "-c", "user.email=ci-bot@local.test"]
txt = open(os.path.join(ROOT, KUS)).read()
open(os.path.join(ROOT, KUS), "w").write(re.sub(r"newTag: \S+", "newTag: 0000dead", txt))
sh("git", *BOT, "commit", "-qam", "ci: mini-erp 0000dead 배포 태그 갱신(잘못된 태그 시험)")
push(); t_bad = time.time(); say("잘못된 태그 푸시")
seen = {}
while time.time() - t_bad < 90:
    pods = kj("-n", "erp", "get", "pods", "-l", "app=mini-erp").get("items", [])
    for p in pods:
        img = p["spec"]["containers"][0]["image"].rsplit(":", 1)[1]; st = p["status"].get("containerStatuses", [{}])[0]
        w = st.get("state", {}).get("waiting", {}).get("reason")
        if img == "0000dead" and w and "bad_wait" not in seen: seen["bad_wait"] = time.time(); seen["reason"] = w; say(f"새 파드 상태 {w} (푸시 후 {seen['bad_wait']-t_bad:.1f}초)")
    a = kj("-n", "argocd", "get", "application", "mini-erp")
    if a["status"]["health"]["status"] == "Degraded" and "degraded" not in seen: seen["degraded"] = time.time(); say(f"ArgoCD Degraded (푸시 후 {seen['degraded']-t_bad:.1f}초)")
    time.sleep(1)
pods = kj("-n", "erp", "get", "pods", "-l", "app=mini-erp").get("items", [])
state = [(p["spec"]["containers"][0]["image"].rsplit(":", 1)[1], [c["status"] for c in p["status"].get("conditions", []) if c["type"] == "Ready"][0],
          p["status"].get("containerStatuses", [{}])[0].get("state", {}).get("waiting", {}).get("reason")) for p in pods]
a90 = kj("-n", "argocd", "get", "application", "mini-erp")["status"]; say(f"90초 시점 ArgoCD sync={a90['sync']['status']} health={a90['health']['status']}")
say(f"90초 시점 파드(이미지 태그, Ready): {state}")
say(f"이 구간 탐침 성공 {probe['ok']} 실패 {probe['fail']}")
ok_bad, fail_bad = probe["ok"], probe["fail"]
sh("git", *BOT, "revert", "--no-edit", "HEAD"); push(); t_rev = time.time(); say("git revert 푸시")
done = None
while time.time() - t_rev < 300:
    d = kj("-n", "erp", "get", "deploy", "mini-erp"); pods = kj("-n", "erp", "get", "pods", "-l", "app=mini-erp").get("items", [])
    a = kj("-n", "argocd", "get", "application", "mini-erp")
    img = d["spec"]["template"]["spec"]["containers"][0]["image"].rsplit(":", 1)[1]
    if img == good and len(pods) == 1 and a["status"]["health"]["status"] == "Healthy" and a["status"]["sync"]["status"] == "Synced": done = time.time(); break
    time.sleep(1)
say(f"복구 완료: 이미지 {good}, 파드 1개 Healthy (revert 푸시 후 {done-t_rev:.1f}초)" if done else "복구 시간 초과")
time.sleep(3); stop.set()
res = {"good_tag": good, "bad_tag": "0000dead", "seconds": {"bad_push_to_ImagePull_status": round(seen["bad_wait"] - t_bad, 1) if "bad_wait" in seen else None,
       "bad_push_to_argocd_degraded": round(seen["degraded"] - t_bad, 1) if "degraded" in seen else None, "revert_push_to_healthy": round(done - t_rev, 1) if done else None},
       "waiting_reason": seen.get("reason"), "probe_during_bad_phase": {"ok": ok_bad, "fail": fail_bad}, "probe_total": {"ok": probe["ok"], "fail": probe["fail"]}, "pods_at_90s": state, "argocd_at_90s": [a90["sync"]["status"], a90["health"]["status"]]}
json.dump(res, open(os.path.join(ROOT, "results", "cicd", "break2_bad_tag_revert.json"), "w"), ensure_ascii=False, indent=1)
open(os.path.join(ROOT, "results", "cicd", "break2_bad_tag_revert.log"), "w").write("\n".join(f"{time.strftime('%H:%M:%S', time.localtime(t))} {m}" for t, m in log) + "\n")
print(json.dumps(res, ensure_ascii=False, indent=1))
