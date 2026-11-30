#!/usr/bin/env python3
"""앱을 JFR·GC 로그를 켠 채로 새로 띄우고, 같은 부하(k6)를 건 상태에서 중간에 jcmd 스레드 덤프·힙 정보와 지표를 떠서 저장한다.
사용: profile.py <label> <rate> [DB_POOL=40] [TOMCAT_THREADS=200] [duration=60]"""
import json
import os
import re
import signal
import subprocess
import sys
import time
import urllib.request

label, rate, *kv = sys.argv[1:]
cfg = dict(x.split("=", 1) for x in kv)
dur = int(cfg.pop("duration", 60))
warm = int(cfg.pop("warmup", 30))
jar = cfg.pop("jar", "base")
ids = cfg.pop("ids", "")
use_jfr = cfg.pop("jfr", "1") == "1"
k6env = [x for x in cfg.pop("k6", "").split(",") if x]
app_env = dict(x.split("=", 1) for x in cfg.pop("appenv", "").split(",") if x)
R = "jvmload/results"
jfr_opts = f"-XX:StartFlightRecording=filename={R}/{label}.jfr,settings=profile,dumponexit=true -Xlog:gc*:file={R}/{label}_gc.log:time,uptime" if use_jfr else ""
env = {**os.environ, "DB_POOL": cfg.get("DB_POOL", "40"), "TOMCAT_THREADS": cfg.get("TOMCAT_THREADS", "200"), "JAR": f"jvmload/jars/{jar}.jar",
       "JAVA_OPTS_EXTRA": jfr_opts, **app_env}
subprocess.run(["pkill", "-f", "Xms1g -Xmx1g"]); time.sleep(2)
app = subprocess.Popen(["jvmload/scripts/start-app.sh"], env=env, stdout=open(f"{R}/{label}_app.log", "w"), stderr=subprocess.STDOUT)
for _ in range(60):
    time.sleep(1)
    try:
        urllib.request.urlopen("http://localhost:18480/actuator/health", timeout=1); break
    except Exception:  # noqa: BLE001
        pass
time.sleep(3)
pid = subprocess.run(["pgrep", "-f", "Xms1g -Xmx1g"], capture_output=True, text=True).stdout.split()[0]
if warm:   # JIT 워밍업: 같은 혼합을 500 TPS 로 먼저 돌린다(측정에서 제외)
    subprocess.run(["python3", "jvmload/scripts/k6run.py", label + "_warmup", "MODE=const", "RATE=500", f"DURATION={warm}s"] + ([f"ITEM_ID_FILE={ids}"] if ids else []) + k6env, stdout=subprocess.DEVNULL)
subprocess.run(["docker", "exec", "erp-jvmload-db", "psql", "-U", "erp", "-d", "erp", "-c", "SELECT pg_stat_statements_reset()"], capture_output=True)
k6 = subprocess.Popen(["python3", "jvmload/scripts/k6run.py", label, "MODE=const", f"RATE={rate}", f"DURATION={dur}s"] + ([f"ITEM_ID_FILE={ids}"] if ids else []) + k6env, stdout=open(f"{R}/{label}_k6.out", "w"))
time.sleep(12 + dur * 0.5)   # setup(품목 200개 생성) 시간 + 부하 중반


def metrics():
    txt = urllib.request.urlopen("http://localhost:18480/actuator/prometheus", timeout=5).read().decode()
    want = ["hikaricp_connections_active", "hikaricp_connections_pending", "hikaricp_connections_max", "hikaricp_connections_idle", "jvm_threads_live_threads",
            "process_cpu_usage", "system_cpu_usage", "tomcat_threads_busy_threads", "tomcat_threads_current_threads", "tomcat_threads_config_max_threads"]
    out = {}
    for ln in txt.splitlines():
        for w in want:
            if ln.startswith(w + "{") or ln.startswith(w + " "):
                out[w] = float(ln.rsplit(" ", 1)[1])
    gc = {}
    for ln in txt.splitlines():
        m = re.match(r'jvm_gc_pause_seconds_(count|sum)\{.*cause="([^"]+)".*\} ([\d.e+-]+)', ln)
        if m:
            gc[f"{m.group(2)}_{m.group(1)}"] = float(m.group(3))
    out["gc_pause"] = gc
    return out


snap = {"metrics": metrics()}
if use_jfr:
    subprocess.run(f"jcmd {pid} Thread.print > {R}/{label}_threads.txt 2>&1", shell=True)
    subprocess.run(f"jcmd {pid} GC.heap_info > {R}/{label}_heap.txt 2>&1", shell=True)
snap["docker_db_cpu"] = subprocess.run(["docker", "stats", "--no-stream", "--format", "{{.CPUPerc}}", "erp-jvmload-db"], capture_output=True, text=True).stdout.strip()
snap["app_ps_cpu"] = subprocess.run(["ps", "-o", "%cpu=,rss=", "-p", pid], capture_output=True, text=True).stdout.strip()
k6.wait()
top = subprocess.run(["docker", "exec", "erp-jvmload-db", "psql", "-U", "erp", "-d", "erp", "-c",
    "select calls, round(total_exec_time::numeric) total_ms, round(mean_exec_time::numeric,3) mean_ms, left(regexp_replace(query,'\\s+',' ','g'),90) q from pg_stat_statements order by total_exec_time desc limit 10"], capture_output=True, text=True).stdout
open(f"{R}/{label}_pg_top.txt", "w").write(top)
snap["metrics_after"] = metrics()
os.kill(int(pid), signal.SIGTERM); app.wait()
json.dump(snap, open(f"{R}/{label}_snapshot.json", "w"), ensure_ascii=False, indent=1)
print(open(f"{R}/{label}_k6.out").read().strip())
print(json.dumps(snap["metrics"], ensure_ascii=False), snap["docker_db_cpu"], snap["app_ps_cpu"])
