import sys, pathlib; sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
"""온콜 시나리오: 원인을 모르는 상태로 알림에서 시작해 런북 순서대로 조회·판단·조치하고 단계별 시간을 잰다.
사용: python scripts/oncall.py OC1|OC2. 시나리오의 장애는 이 스크립트가 주입하지만, 진단 단계는 알림 이후의 관측값(메트릭, 로그, trace_id)만 쓴다.
사람이 읽고 판단하는 시간은 들어 있지 않다(명령 실행·조회 시간만)."""
import collections, json, subprocess, time
import lab, chaos

steps = []
def step(name):
    class _S:
        def __enter__(s): s.t = time.time(); return s
        def __exit__(s, *a): steps.append({"step": name, "seconds": round(time.time() - s.t, 2)})
    return _S()

def recent_logs(since_s=60):
    out = subprocess.run(["docker", "compose", "logs", "--no-log-prefix", "--since", f"{since_s}s"], cwd=lab.ROOT, capture_output=True, text=True).stdout.splitlines()
    rows = []
    for l in out:
        try: rows.append(json.loads(l))
        except Exception: pass
    return rows

PROBE = ("import time,psycopg;t=time.time()\n"
         "try:\n c=psycopg.connect('postgresql://erp:erp@toxiproxy:5433/erp',connect_timeout=15);c.execute('select 1').fetchone();print('OK',round((time.time()-t)*1000))\n"
         "except Exception as e: print('FAIL',type(e).__name__,round((time.time()-t)*1000))")

def probe_db():
    out = subprocess.run(["docker", "compose", "exec", "-T", "api", "python", "-c", PROBE], cwd=lab.ROOT, capture_output=True, text=True).stdout.strip()
    return out

def run(sc):
    chaos.recreate_api(); chaos.baseline()
    t0 = time.time()
    if sc == "OC1": lab.proxy_enable("pricing", False)                 # 가격 서비스 연결 거부(원인은 진단 단계에서 모른다고 가정)
    else: lab.add_toxic("pg", "lat", "latency", {"latency": 1200, "jitter": 100})   # DB 지연
    name, t_alert = chaos.poll_first_page(t0, ["ErrorBudgetBurnPage", "LatencyBudgetBurnPage", "TargetDown"], 120)
    t_ack = time.time()
    with step("1 알림 확인: 어떤 SLO 가 얼마나 타고 있나(Prometheus)"):
        sli = {"error_ratio_1m": lab.prom("sli:client_error_ratio:rate1m"), "slow_ratio_1m": lab.prom("sli:client_slow_ratio:rate1m")}
    with step("2 로그 요약: 최근 60초 api 오류 유형과 구간별 시간"):
        rows = [r for r in recent_logs(int(time.time() - t0) + 2) if r.get("service") == "api"]
        errs = collections.Counter((r.get("error") or "ok")[:60] for r in rows)
        n = max(len(rows), 1); db_avg = sum(r["db_ms"] for r in rows) / n; dep_avg = sum(r["dep_ms"] for r in rows) / n
    with step("3 trace_id 로 한 요청 추적(api, pricing 로그 결합)"):
        bad = next((r for r in reversed(rows) if r["status"] >= 500 or r["latency_ms"] > 500), None)
        tid = bad["trace_id"] if bad else None
        joined = [r for r in recent_logs(int(time.time() - t0) + 2) if r.get("trace_id") == tid] if tid else []
        seen = sorted({r["service"] for r in joined})
    with step("3b DB 경로 직접 프로브(api 컨테이너에서 연결 + SELECT 1 시간)"):
        probe = probe_db(); slow_db = sorted(r["db_ms"] for r in rows if r["db_ms"] > 0); p90_db = slow_db[int(len(slow_db) * 0.9)] if slow_db else 0
    with step("4 원인 판단(결정 규칙)"):
        pool_err = bad is not None and "Pool" in (bad.get("error") or "")
        pm = probe.split()
        if pool_err and pm and pm[0] == "OK" and int(pm[1]) > 500: cause, action = f"DB 응답 지연(프로브 연결+조회 {pm[1]}ms)", "db_latency"
        elif pool_err and pm and pm[0] == "FAIL" and int(pm[2]) < 1000: cause, action = f"DB 연결 실패(프로브가 {pm[2]}ms 안에 {pm[1]})", "db_conn"
        elif dep_avg > 0 and "pricing" not in seen: cause, action = "가격 서비스 연결 실패(요청이 pricing 에 도달하지 않음)", "dep_down"
        else: cause, action = "분류 불가", "none"
    t_rem = time.time()
    with step("5 조치"):
        if action == "db_latency": lab.del_toxic("pg", "lat")
        elif action == "dep_down": lab.proxy_enable("pricing", True)
        elif action == "db_conn": lab.proxy_enable("pg", True)
    with step("6 복구 확인(성공률 99% 이상, 지연 초과 5% 미만이 10초 지속)"):
        t_rec = chaos.wait_recovery(t_rem, 120)
    res = {"scenario": sc, "first_alert": name, "mttd_s": round(t_alert - t0, 1), "diagnosis": {"sli": sli, "error_types": dict(errs), "db_ms_avg": round(db_avg, 1), "db_probe": probe, "dep_ms_avg": round(dep_avg, 1), "trace_id": tid, "services_in_trace": seen, "cause": cause},
           "steps": steps, "diagnosis_to_remediation_s": round(t_rem - t_ack, 1), "mttr_s": round(t_rec - t0, 1) if t_rec else None, "alert_to_recovery_s": round(t_rec - t_alert, 1) if t_rec else None}
    (lab.ROOT / f"results/oncall_{sc}.json").write_text(json.dumps(res, ensure_ascii=False, indent=1)); print(json.dumps(res, ensure_ascii=False, indent=1))

if __name__ == "__main__": run(sys.argv[1])
