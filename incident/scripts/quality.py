import sys, pathlib; sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
"""알림 품질: 같은 트래픽에서 고정 임계값 알림과 번 레이트 알림을 비교한다. 사용: python scripts/quality.py A|B|C|E. AI와 함께 작성한 코드다.
주입: 가격 서비스 프록시에 reset_peer 독성을 주어 요청의 일부(toxicity)를 실패시킨다. api 는 대체 응답이 없는 설정(PRICING_FALLBACK=0)이다."""
import json, time
import lab, chaos

def inject(p): lab.add_toxic("pricing", "reset", "reset_peer", {"timeout": 0}, toxicity=p)
def clear(): lab.del_toxic("pricing", "reset")

SCEN = {
    "A": ("순간 장애: 3초 동안 100% 실패(경보가 울리면 안 되는 상황)", 30),
    "B": ("느린 번: 4% 실패가 240초 지속(오류율 5% 임계값 아래, 버짓은 4배로 소모)", 240),
    "C": ("중간 장애: 8% 실패가 120초 지속", 120),
    "E": ("깜박임: 30% 실패 10초 켜짐, 20초 꺼짐 반복 150초", 150),
}

def run(sc):
    desc, dur = SCEN[sc]; chaos.recreate_api(); chaos.baseline(quiet=200)       # 3분 창이 완전히 비도록 200초 무장애
    t0 = time.time()
    if sc == "A": inject(1.0); time.sleep(3); clear(); time.sleep(27)
    elif sc == "B": inject(0.04); time.sleep(dur); clear()
    elif sc == "C": inject(0.08); time.sleep(dur); clear()
    elif sc == "E":
        while time.time() < t0 + dur:
            inject(0.30); time.sleep(10); clear(); time.sleep(20)
    t_end = time.time(); time.sleep(60)       # 해소(resolved)까지 관찰
    al = [a for a in lab.alerts(t0) if a["alertname"] != "Watchdog"]
    names = sorted({a["alertname"] for a in al}); out = {}
    for n in names:
        fs = [a["recv_ts"] for a in al if a["alertname"] == n and a["status"] == "firing"]; rs = [a["recv_ts"] for a in al if a["alertname"] == n and a["status"] == "resolved"]
        out[n] = {"first_firing_s": round(min(fs) - t0, 1) if fs else None, "firing_notifications": len(fs), "resolved_notifications": len(rs), "family": next(a["labels"].get("family") for a in al if a["alertname"] == n), "severity": next(a["labels"].get("severity") for a in al if a["alertname"] == n)}
    tl = lab.timeline(t0, t_end); tot = sum(x["ok"] + x["fail"] for x in tl); bad = sum(x["fail"] for x in tl)
    res = {"scenario": sc, "description": desc, "injection_seconds": round(t_end - t0), "client_requests": tot, "client_failed": bad, "failed_ratio": round(bad / tot, 4) if tot else None, "alerts": out,
           "all_alerts_in_window": [n for n in ["ErrorBudgetBurnPage", "ErrorBudgetBurnWarn", "LatencyBudgetBurnPage", "LatencyBudgetBurnWarn", "ThresholdErrorRate", "ThresholdLatencyP95", "TargetDown"] if n not in out]}
    (lab.ROOT / f"results/quality_{sc}.json").write_text(json.dumps(res, ensure_ascii=False, indent=1)); print(json.dumps(res, ensure_ascii=False, indent=1))

if __name__ == "__main__": run(sys.argv[1])
