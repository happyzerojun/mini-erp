#!/usr/bin/env python3
"""MSA 실험 실행기. 모놀리스와 MSA(재고·회계·게이트웨이)를 같은 부하로 비교하고 장애 시나리오를 돌린다.
전제: mvn package로 jar를 만들어 두었고 Docker가 켜져 있다. 라운드마다 Kafka와 DB를 새로 만든다.
사용: python3 msa/experiments/run_experiments.py [라운드 수=3]
결과: results/msa-runs/round<N>.json, results/msa-experiments.md
"""
import json, os, signal, subprocess, sys, time, urllib.request, urllib.error
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
COMPOSE = ["docker", "compose", "-f", str(ROOT / "msa/docker-compose.msa.yml")]
LOGDIR = Path(os.environ.get("TMPDIR", "/tmp")) / "msa-logs"
LOGDIR.mkdir(parents=True, exist_ok=True)
JAVA = os.environ.get("JAVA_BIN", "/Library/Java/JavaVirtualMachines/temurin-21.jdk/Contents/Home/bin/java")
PG = "jdbc:postgresql://127.0.0.1:15434/"
KAFKA = "127.0.0.1:19092"
HEAP = "-Xmx512m"
procs = {}


def sh(cmd, **kw):
    return subprocess.run(cmd, check=True, capture_output=True, text=True, **kw).stdout


def psql(db, sql):
    return sh(["docker", "exec", "msa-db", "psql", "-U", "erp", "-d", db, "-tA", "-c", sql]).strip()


def start(name, jar, env, args=()):
    e = dict(os.environ, **env, JAVA_TOOL_OPTIONS=HEAP)
    log = open(LOGDIR / f"{name}.log", "w")
    procs[name] = (subprocess.Popen([JAVA, "-jar", str(jar), *args], env=e, stdout=log, stderr=subprocess.STDOUT), jar, env, args)


def kill(name, hard=True):
    p = procs[name][0]
    p.send_signal(signal.SIGKILL if hard else signal.SIGTERM)
    p.wait(30)


def restart(name, extra=None):
    _, jar, env, args = procs[name]
    env = dict(env, **(extra or {}))
    start(name, jar, env, args)


def http(method, url, body=None, timeout=15):
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(url, data=data, method=method, headers={"Content-Type": "application/json"})
    t = time.perf_counter()
    try:
        with urllib.request.urlopen(req, timeout=timeout) as r:
            return r.status, r.read().decode(), (time.perf_counter() - t) * 1000
    except urllib.error.HTTPError as e:
        return e.code, e.read().decode(), (time.perf_counter() - t) * 1000
    except Exception as e:
        return -1, str(e), (time.perf_counter() - t) * 1000


def wait(url, secs=120):
    end = time.time() + secs
    while time.time() < end:
        if http("GET", url, timeout=2)[0] == 200:
            return
        time.sleep(0.5)
    raise RuntimeError(f"기동 실패: {url}")


def until(fn, secs=120, step=0.05):
    t = time.perf_counter()
    while time.perf_counter() - t < secs:
        if fn():
            return round((time.perf_counter() - t) * 1000)
        time.sleep(step)
    return -1


def load(base, ids, ops, threads, date=None):
    args = [JAVA, str(ROOT / "msa/experiments/LoadClient.java"), base, ",".join(map(str, ids)), str(ops), str(threads)] + ([date] if date else [])
    out = sh(args, env=dict(os.environ, JAVA_TOOL_OPTIONS=""))
    return {k: float(v) for k, v in (l.split("=") for l in out.strip().splitlines())}


def infra_reset():
    subprocess.run(COMPOSE + ["down", "-v"], capture_output=True)
    sh(COMPOSE + ["up", "-d"])
    until(lambda: subprocess.run(["docker", "exec", "msa-db", "pg_isready", "-U", "erp"], capture_output=True).returncode == 0, 60, 0.5)
    time.sleep(3)
    for db in ("inventory", "accounting"):
        psql("erp", f"create database {db}")
    time.sleep(8)  # Kafka 기동 대기


def make_items(base, n=20, stock=1_000_000):
    ids = []
    for i in range(n):
        s, b, _ = http("POST", base + "/api/items", {"code": f"I{int(time.time()*1000)}-{i}", "name": f"품목{i}", "standardCost": 100})
        iid = json.loads(b)["id"]
        ids.append(iid)
        http("POST", base + "/api/stock/receipts", {"itemId": iid, "qty": stock, "unitCost": 100})
    return ids


def pg_env(db, extra=None):
    return dict({"DB_URL": PG + db, "DB_USER": "erp", "DB_PASSWORD": "erp", "KAFKA_BOOTSTRAP": KAFKA, "DDL_AUTO": "update"}, **(extra or {}))


def accounting_entries():
    return int(psql("accounting", "select count(*) from journal_entry"))


def round_run(n):
    R = {}
    infra_reset()
    mono, inv, acc, gw = ROOT / "target/mini-erp-0.1.0.jar", ROOT / "msa/inventory-service/target/inventory-service-0.1.0.jar", \
        ROOT / "msa/accounting-service/target/accounting-service-0.1.0.jar", ROOT / "msa/gateway/target/gateway-0.1.0.jar"

    # ---- A. 모놀리스: 한 트랜잭션(재고+수불+전표+감사 로그)
    start("mono", mono, {"SPRING_PROFILES_ACTIVE": "postgres", "DB_URL": PG + "erp", "DB_USER": "erp", "DB_PASSWORD": "erp", "DDL_AUTO": "update"}, ["--server.port=18490"])
    wait("http://127.0.0.1:18490/actuator/health")
    ids = make_items("http://127.0.0.1:18490")
    load("http://127.0.0.1:18490", ids, 400, 4)
    R["mono"] = load("http://127.0.0.1:18490", ids, 3000, 16)
    sh(["true"]); kill("mono", hard=False)

    # ---- B. MSA: 게이트웨이 경유
    start("inventory", inv, pg_env("inventory"))
    start("accounting", acc, pg_env("accounting"))
    start("gateway", gw, {})
    for u in ("18481", "18482", "18480"):
        wait(f"http://127.0.0.1:{u}/actuator/health")
    GW, ACC, INV = "http://127.0.0.1:18480", "http://127.0.0.1:18482", "http://127.0.0.1:18481"
    ids = make_items(GW)
    load(GW, ids, 400, 4)
    expected = 20 + 400
    R["msa_warm_drain_ms"] = until(lambda: accounting_entries() == expected, 60)
    R["msa"] = load(GW, ids, 3000, 16)
    expected += 3000
    R["msa_journal_lag_ms"] = until(lambda: accounting_entries() == expected, 60)
    R["msa_journals"] = accounting_entries()
    R["msa_expected"] = expected
    R["msa_debit_eq_credit"] = psql("accounting", "select sum(debit)=sum(credit) from journal_line") == "t"

    # ---- C. 회계 서비스 장애: 프로세스를 죽이고 출고 500건
    kill("accounting")
    R["acct_down_load"] = load(GW, ids, 500, 8)
    expected += 500
    s, b, ms = http("GET", GW + "/api/accounting/journals/count")
    R["acct_down_gateway_status"], R["acct_down_gateway_ms"] = s, round(ms)
    R["acct_down_inventory_outbox_pending"] = int(psql("inventory", "select count(*) from outbox_event where published_at is null"))
    R["acct_down_journals_missing"] = expected - accounting_entries()
    restart("accounting")
    t0 = time.perf_counter()
    wait(ACC + "/actuator/health")
    R["acct_restart_boot_ms"] = round((time.perf_counter() - t0) * 1000)
    R["acct_catchup_after_up_ms"] = until(lambda: accounting_entries() == expected, 120)
    R["acct_journals_after"] = accounting_entries()
    R["acct_expected_after"] = expected

    # ---- E1b. 회계 소비자 스레드 3개(그대로 두고 설정만 바꿔 재기동)로 같은 부하
    kill("accounting", hard=False)
    restart("accounting", {"KAFKA_CONCURRENCY": "3"})
    wait(ACC + "/actuator/health")
    time.sleep(5)
    R["msa_c3"] = load(GW, ids, 3000, 16)
    expected += 3000
    R["msa_c3_journal_lag_ms"] = until(lambda: accounting_entries() == expected, 120)

    # ---- E2b. 같은 장애를 세션 타임아웃 10초로(소비자 스레드 3개 유지)
    kill("accounting", hard=False)
    restart("accounting", {"KAFKA_CONCURRENCY": "3", "KAFKA_SESSION_TIMEOUT_MS": "10000"})
    wait(ACC + "/actuator/health")
    time.sleep(5)
    kill("accounting")
    load(GW, ids, 500, 8)
    expected += 500
    restart("accounting")
    t0 = time.perf_counter()
    wait(ACC + "/actuator/health")
    R["acct_restart_boot_ms_s10"] = round((time.perf_counter() - t0) * 1000)
    R["acct_catchup_after_up_ms_s10"] = until(lambda: accounting_entries() == expected, 120)

    # ---- D. 마감 기간 출고: 회계가 거절 → 재고 보상
    before = int(psql("inventory", "select sum(qty) from stock"))
    comp0 = int(psql("inventory", "select count(*) from stock_ledger where reason='COMPENSATION'"))
    http("POST", GW + "/api/accounting/periods/2026-10/close")
    R["comp_load"] = load(GW, ids, 200, 8, "2026-10-15")
    sold_after_ship = int(psql("inventory", "select sum(qty) from stock"))
    R["comp_time_ms"] = until(lambda: int(psql("inventory", "select count(*) from stock_ledger where reason='COMPENSATION'")) - comp0 == 200, 60, 0.1)
    time.sleep(1)
    R["comp_stock_before"], R["comp_stock_after"] = before, int(psql("inventory", "select sum(qty) from stock"))
    R["comp_stock_right_after_ship"] = sold_after_ship
    R["comp_journals_unchanged"] = accounting_entries() == expected
    R["comp_ledger_matches_stock"] = psql("inventory", "select count(*) from stock s where s.qty <> (select coalesce(sum(qty_change),0) from stock_ledger l where l.item_id = s.item_id)") == "0"

    # ---- E. 회계 서비스 지연: 타임아웃 1초, 서킷브레이커(윈도 10, 최소 5건, 실패율 50%)
    base = load(GW, ids, 500, 8)
    R["slow_baseline_ship"] = base
    http("POST", ACC + "/api/accounting/admin/fault-delay?ms=3000")
    calls = []
    for _ in range(12):
        s, _, ms = http("GET", GW + "/api/accounting/trial-balance")
        calls.append((s, round(ms)))
    R["slow_calls"] = calls
    bg = subprocess.Popen([JAVA, str(ROOT / "msa/experiments/LoadClient.java"), GW, ",".join(map(str, ids)), "500", "8"], stdout=subprocess.PIPE, text=True,
                          env=dict(os.environ, JAVA_TOOL_OPTIONS=""))
    during = []
    for _ in range(10):
        s, _, ms = http("GET", GW + "/api/accounting/trial-balance")
        during.append((s, round(ms)))
    R["slow_calls_during_ship_load"] = during
    R["slow_ship_during"] = {k: float(v) for k, v in (l.split("=") for l in bg.communicate()[0].strip().splitlines())}
    http("POST", ACC + "/api/accounting/admin/fault-delay?ms=0")
    time.sleep(11)  # open → half-open 대기(10초)
    rec = []
    for _ in range(5):
        s, _, ms = http("GET", GW + "/api/accounting/trial-balance")
        rec.append((s, round(ms)))
    R["slow_recovery_calls"] = rec

    for p in ("gateway", "inventory", "accounting"):
        kill(p, hard=False)
    (ROOT / "results/msa-runs").mkdir(parents=True, exist_ok=True)
    (ROOT / f"results/msa-runs/round{n}.json").write_text(json.dumps(R, ensure_ascii=False, indent=1))
    return R


if __name__ == "__main__":
    rounds = int(sys.argv[1]) if len(sys.argv) > 1 else 3
    try:
        for n in range(1, rounds + 1):
            print(f"== 라운드 {n}", flush=True)
            r = round_run(n)
            print(json.dumps({k: r[k] for k in ("mono", "msa", "msa_journal_lag_ms", "msa_c3_journal_lag_ms", "acct_catchup_after_up_ms", "acct_catchup_after_up_ms_s10", "comp_time_ms")}, ensure_ascii=False), flush=True)
    finally:
        for name, (p, *_ ) in procs.items():
            if p.poll() is None:
                p.kill()
        subprocess.run(COMPOSE + ["down", "-v"], capture_output=True)
