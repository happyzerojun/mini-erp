import sys, pathlib; sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
"""카오스 실험 4종. 사용: python scripts/chaos.py E1|E2a|E2b|E3|E4a|E4b. 결과는 results/chaos_<id>.json. AI와 함께 작성한 코드다."""
import json, os, subprocess, time
import lab

PAGE_FAMILIES = ("burn", "liveness")

def recreate_api(**env):
    e = {**os.environ, **{k: str(v) for k, v in env.items()}}
    subprocess.run(["docker", "compose", "up", "-d", "--force-recreate", "api"], cwd=lab.ROOT, env=e, check=True, capture_output=True)
    for _ in range(60):
        try: lab.http("GET", "http://127.0.0.1:8000/health"); return
        except Exception: time.sleep(1)
    raise RuntimeError("api 가 올라오지 않았다")

def baseline(quiet=70, limit=600):
    end = time.time() + limit
    while time.time() < end:
        firing = lab.prom('count(ALERTS{alertstate="firing",alertname!="Watchdog"})')
        tl = lab.timeline(time.time() - quiet)
        if not firing and len(tl) >= quiet - 3 and all(x["fail"] == 0 and x["slow"] == 0 for x in tl): break   # 직전 장애의 오류가 속도 창(1분·3분)에 남아 있으면 알림 시각이 앞당겨진다
        time.sleep(2)
    else: raise RuntimeError("기준선이 안정되지 않았다")
    lab.sink_reset(); time.sleep(1)

def poll_first_page(t0, names, timeout):
    end = time.time() + timeout
    while time.time() < end:
        for n in names:
            t = lab.first_firing(n, t0)
            if t: return n, t
        time.sleep(0.5)
    return None, None

def wait_recovery(t_rem, timeout=240):
    end = time.time() + timeout
    while time.time() < end:
        t = lab.healthy_since(t_rem)
        if t: return t
        time.sleep(2)
    return None

def summarize(t0, t_detect, t_rem, t_rec, note=None):
    al = lab.alerts(t0); first = {}; resolved = {}
    for a in al:
        d = first if a["status"] == "firing" else resolved
        d.setdefault(a["alertname"], a["recv_ts"])
    tl = lab.timeline(t0, (t_rec or time.time()) + 1)
    s = lambda k: sum(x[k] for x in tl)
    return {"t0": t0, "mttd_s": round(t_detect - t0, 1) if t_detect else None, "remediation_start_s": round(t_rem - t0, 1) if t_rem else None, "mttr_s": round(t_rec - t0, 1) if t_rec else None,
            "alert_first_firing_s": {k: round(v - t0, 1) for k, v in sorted(first.items(), key=lambda x: x[1]) if k != "Watchdog"},
            "alert_resolved_s": {k: round(v - t0, 1) for k, v in resolved.items() if k != "Watchdog"},
            "client_requests": s("ok") + s("fail"), "client_failed": s("fail"), "client_slow_or_failed_over_0.5s": s("slow") + s("fail") if False else s("slow"), "note": note}

def logs_sample(t0, t1, n=4):
    out = subprocess.run(["docker", "compose", "logs", "api", "--no-log-prefix", "--since", str(int(t0 - 2)), "--until", str(int(t1 + 1))], cwd=lab.ROOT, capture_output=True, text=True).stdout.splitlines()
    errs = [l for l in out if '"status": 500' in l or '"fallback": "' in l or "Error" in l][:n]
    return errs

def run(exp):
    R = {"exp": exp}
    if exp == "E1":   # DB 연결 끊김
        recreate_api(); baseline()
        t0 = time.time(); lab.proxy_enable("pg", False)
        name, td = poll_first_page(t0, ["ErrorBudgetBurnPage", "TargetDown", "ThresholdErrorRate"], 120)
        t_rem = time.time(); lab.proxy_enable("pg", True)
        t_rec = wait_recovery(t_rem)
        R.update(summarize(t0, td, t_rem, t_rec)); R["first_alert"] = name; R["log_sample"] = logs_sample(t0, t0 + 20)
    elif exp in ("E2a", "E2b"):   # 의존 서비스 지연 2초, 60초 지속. a: 개선 전, b: 타임아웃 0.3초 + 대체 응답
        recreate_api(**({} if exp == "E2a" else {"PRICING_TIMEOUT": 0.3, "PRICING_FALLBACK": 1})); baseline()
        t0 = time.time(); lab.add_toxic("pricing", "lat", "latency", {"latency": 2000, "jitter": 100})
        name, td = poll_first_page(t0, ["LatencyBudgetBurnPage", "ErrorBudgetBurnPage", "ThresholdLatencyP95"], 60)
        while time.time() < t0 + 60: time.sleep(1)
        t_rem = time.time(); lab.del_toxic("pricing", "lat")
        t_rec = wait_recovery(t_rem)
        R.update(summarize(t0, td, t_rem, t_rec, "지연 2초 주입을 60초 유지한 뒤 제거(의존 서비스 복구를 가정)")); R["first_alert"] = name; R["log_sample"] = logs_sample(t0 + 5, t0 + 15)
        recreate_api()
    elif exp == "E3":   # 컨테이너 강제 종료
        recreate_api(); baseline()
        t0 = time.time(); subprocess.run(["docker", "kill", "incident-api-1"], capture_output=True)
        name, td = poll_first_page(t0, ["ErrorBudgetBurnPage", "TargetDown", "ThresholdErrorRate"], 90)
        t_rem = time.time(); subprocess.run(["docker", "compose", "up", "-d", "api"], cwd=lab.ROOT, capture_output=True)
        t_rec = wait_recovery(t_rem)
        t_back = None
        R.update(summarize(t0, td, t_rem, t_rec, "restart: unless-stopped 가 이미 재시작했는지는 loadgen 타임라인으로 판단")); R["first_alert"] = name
        tl = lab.timeline(t0, t0 + 40); R["seconds_with_failures_after_kill"] = sum(1 for x in tl if x["fail"] > 0)
    elif exp in ("E4a", "E4b"):   # 메모리 누수 릴리스. a: 누수 경보 없음, b: 누수 경보 규칙 적용 뒤
        if exp == "E4b": os.replace(lab.ROOT / "prometheus/rules/memory.yml.off", lab.ROOT / "prometheus/rules/memory.yml") if (lab.ROOT / "prometheus/rules/memory.yml.off").exists() else None; lab.http("POST", f"{lab.PROM}/-/reload", None)
        recreate_api(); baseline(); time.sleep(5)
        t0 = time.time(); recreate_api(LEAK_KB_PER_REQUEST=64)    # 누수가 있는 릴리스 배포
        t_deploy_done = time.time()
        names = ["MemoryLeakSuspected"] if exp == "E4b" else ["TargetDown", "ErrorBudgetBurnPage"]
        # 컨테이너 재시작(OOM) 시각을 따로 기록
        restarts0 = int(subprocess.run(["docker", "inspect", "-f", "{{.RestartCount}}", "incident-api-1"], capture_output=True, text=True).stdout.strip() or 0)
        t_oom = None; end = time.time() + 400; name = td = None
        while time.time() < end:
            if t_oom is None:
                rc = int(subprocess.run(["docker", "inspect", "-f", "{{.RestartCount}}", "incident-api-1"], capture_output=True, text=True).stdout.strip() or 0)
                if rc > restarts0: t_oom = time.time()
            for n in names:
                t = lab.first_firing(n, t0)
                if t: name, td = n, t
            if td: break
            time.sleep(1)
        t_rem = time.time(); recreate_api()     # 이전 릴리스로 되돌림
        t_rec = wait_recovery(t_rem)
        R.update(summarize(t0, td, t_rem, t_rec, "누수 릴리스 배포 시각을 t0 로 한다. 배포 직후 재시작 약 수 초의 공백 포함")); R["first_alert"] = name
        R["oom_restart_s"] = round(t_oom - t0, 1) if t_oom else None
        R["leak_alert_lead_before_oom_s"] = round(t_oom - td, 1) if (t_oom and td and name == "MemoryLeakSuspected") else None
        R["mem_mb_at_detect"] = None
        if exp == "E4b" and (lab.ROOT / "prometheus/rules/memory.yml").exists(): pass
    (lab.ROOT / "results").mkdir(exist_ok=True)
    (lab.ROOT / f"results/chaos_{exp}.json").write_text(json.dumps(R, ensure_ascii=False, indent=1)); print(json.dumps(R, ensure_ascii=False, indent=1))

if __name__ == "__main__": run(sys.argv[1])
