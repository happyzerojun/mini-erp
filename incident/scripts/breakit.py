import sys, pathlib; sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
"""망가뜨리기. B1: 알림 경로 자체가 죽는 경우(Alertmanager, Prometheus). B2: 알림 폭주(그룹화·억제 없음 대 있음). AI와 함께 작성한 코드다."""
import json, os, subprocess, time
import lab, chaos

def compose(*a, env=None): return subprocess.run(["docker", "compose", *a], cwd=lab.ROOT, env={**os.environ, **(env or {})}, capture_output=True, text=True)
def heartbeat_age(): return lab.http("GET", f"{lab.SINK}/heartbeat")["age_s"]

def b1(target):
    chaos.recreate_api(); chaos.baseline(); time.sleep(20)
    assert heartbeat_age() is not None and heartbeat_age() < 20, "Watchdog 하트비트가 정상이어야 한다"
    t_kill = time.time(); compose("stop", target)
    # 알림 경로가 죽은 직후에 실제 장애를 낸다(DB 끊김 60초)
    time.sleep(5); t0 = time.time(); lab.proxy_enable("pg", False)
    stale_at = None; end = t0 + 60
    while time.time() < end:
        a = heartbeat_age()
        if stale_at is None and (a is None or a > 30): stale_at = time.time()      # 외부 점검 규칙: 하트비트 30초 초과 = 알림 경로 사망
        time.sleep(1)
    alerts_during = [a for a in lab.alerts(t0) if a["alertname"] != "Watchdog" and a["status"] == "firing"]
    lab.proxy_enable("pg", True)
    tl = lab.timeline(t0, time.time()); failed = sum(x["fail"] for x in tl)
    t_restore = time.time(); compose("start", target)
    # 복구 뒤 장애는 이미 끝났다. 알림 경로 복구 시각만 잰다
    t_hb = None; end = time.time() + 90
    while time.time() < end:
        a = heartbeat_age()
        if a is not None and a < 10 and lab.alerts(t_restore): t_hb = time.time(); break
        time.sleep(1)
    res = {"target": target, "db_outage_s": 60, "client_failed_during_outage": failed, "alerts_received_during_outage": len(alerts_during),
           "time_from_path_death_to_heartbeat_stale_detection_s": round(stale_at - t_kill, 1) if stale_at else None,
           "time_from_restart_to_first_heartbeat_s": round(t_hb - t_restore, 1) if t_hb else None}
    return res

def b2(config):
    env = {"AM_CONFIG": config}; compose("up", "-d", "--force-recreate", "alertmanager", env=env); time.sleep(5)
    chaos.recreate_api(); chaos.baseline(); lab.sink_reset(); time.sleep(1)
    t0 = time.time(); lab.proxy_enable("pg", False); time.sleep(120); lab.proxy_enable("pg", True); t1 = time.time(); time.sleep(40)
    al = [a for a in lab.alerts(t0) if a["alertname"] != "Watchdog"]
    firing = [a for a in al if a["status"] == "firing"]
    return {"config": config, "outage_s": 120, "window_s": round(time.time() - t0), "webhook_posts": len({a["recv_ts"] for a in al}), "alert_entries": len(al), "firing_entries": len(firing), "distinct_alertnames": sorted({a["alertname"] for a in firing}),
            "first_firing_s": round(min(a["recv_ts"] for a in firing) - t0, 1) if firing else None}

def b1c():
    """Prometheus 가 죽은 뒤 Watchdog 하트비트가 낡았다고 판정되기까지 걸리는 시간(최대 420초 관찰)."""
    chaos.recreate_api(); chaos.baseline(); time.sleep(20)
    t_kill = time.time(); compose("stop", "prometheus"); stale = None
    while time.time() < t_kill + 420:
        a = heartbeat_age()
        if a is None or a > 30: stale = time.time(); break
        time.sleep(2)
    compose("start", "prometheus")
    return {"target": "prometheus", "observed_max_s": 420, "heartbeat_stale_after_s": round(stale - t_kill, 1) if stale else None}

if __name__ == "__main__":
    k = sys.argv[1]
    if k == "B1a": r = b1("alertmanager")
    elif k == "B1b": r = b1("prometheus")
    elif k == "B1c": r = b1c()
    elif k == "B2a": r = b2("alertmanager-nogroup.yml")
    elif k == "B2b": r = b2("alertmanager.yml")
    compose("up", "-d", "--force-recreate", "alertmanager", env={"AM_CONFIG": "alertmanager.yml"})
    r["id"] = k; (lab.ROOT / f"results/break_{k}.json").write_text(json.dumps(r, ensure_ascii=False, indent=1)); print(json.dumps(r, ensure_ascii=False, indent=1))
