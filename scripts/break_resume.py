#!/usr/bin/env python3
"""망가뜨리기 2: 소비자를 SIGKILL 로 죽였다가 다시 띄웠을 때 유실·중복이 생기는가.
변형 A(after_unique): 반영 후 커밋 + 유니크 인덱스(기본 설정)
변형 B(before_unique): 반영 전에 커밋(COMMIT_MODE=before) + 유니크 인덱스
변형 C(after_nounique): 반영 후 커밋 + 유니크 인덱스 없음
각 변형을 서로 다른 kill 시점으로 3회 돌리고, 원본 이벤트와 DB 를 대조한다."""
import asyncio
import json
import os
import signal
import subprocess
import sys
import time
import urllib.request
import uuid

sys.path.insert(0, ".")
from aiokafka.admin import AIOKafkaAdminClient, NewTopic  # noqa: E402
from pymongo import MongoClient  # noqa: E402

from scripts.produce_events import make_events, send  # noqa: E402

KAFKA, MONGO = "localhost:19092", "mongodb://localhost:27018/?directConnection=true"
N, ITEMS = 6000, 50
VARIANTS = [("after_unique", "after", True), ("before_unique", "before", True), ("after_nounique", "after", False)]
KILL_AT = [1000, 1800, 2600]


def stats(port):
    try:
        return json.loads(urllib.request.urlopen(f"http://localhost:{port}/stats", timeout=1).read())
    except Exception:  # noqa: BLE001
        return None


def lag(group):
    out = subprocess.run(["docker", "exec", "erp-pyq-kafka", "/opt/kafka/bin/kafka-consumer-groups.sh", "--bootstrap-server", "localhost:9092",
                          "--describe", "--group", group], capture_output=True, text=True).stdout
    total, seen = 0, False
    for ln in out.splitlines():
        p = ln.split()
        # 열: GROUP TOPIC PARTITION CURRENT-OFFSET LOG-END-OFFSET LAG CONSUMER-ID HOST CLIENT-ID (소비자가 없으면 뒤 열이 '-')
        if len(p) >= 6 and p[2].isdigit() and p[5].isdigit():
            total += int(p[5]); seen = True
    return total if seen else None


def start(env, port):
    e = {**os.environ, **env}
    return subprocess.Popen([sys.executable, "-m", "uvicorn", "--factory", "app.main:create_app", "--port", str(port), "--log-level", "warning"],
                            env=e, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)


async def run_one(name, mode, unique, kill_at, idx):
    tag = uuid.uuid4().hex[:6]
    topic, db, group, port = f"break2-{tag}", f"break2_{tag}", f"g-{tag}", 18600 + idx
    admin = AIOKafkaAdminClient(bootstrap_servers=KAFKA); await admin.start(); await admin.create_topics([NewTopic(topic, 3, 1)])
    mc = MongoClient(MONGO, tz_aware=True)
    d = mc[db]
    if not unique:   # 유니크 인덱스 없이 조회용 인덱스만 만든다
        d.events.create_index([("item_id", 1), ("occurred_at", -1), ("event_id", -1)], name="ix_item_time")
    evs = make_events(N, ITEMS, seed=21 + idx)
    await send(evs, KAFKA, topic)
    env = {"KAFKA_TOPIC": topic, "KAFKA_GROUP": group, "MONGO_DB": db, "COMMIT_MODE": mode, "ENSURE_INDEXES": "true" if unique else "false"}
    p = start(env, port)
    t0 = time.time(); applied_seen = 0
    while time.time() - t0 < 120:
        s = stats(port)
        if s:
            applied_seen = s["applied"]
            if applied_seen >= kill_at:
                break
        time.sleep(0.02)
    os.kill(p.pid, signal.SIGKILL); p.wait()
    stored_at_kill = d.events.count_documents({})
    p2 = start(env, port)
    t1 = time.time(); stable = 0; last = -1
    while time.time() - t1 < 150:
        time.sleep(1.0)
        c = d.events.count_documents({})
        lg = lag(group)
        stable = stable + 1 if (c == last and lg == 0) else 0
        last = c
        if stable >= 4:
            break
    s2 = stats(port) or {}
    p2.terminate(); p2.wait()
    present = set(d.events.distinct("event_id"))
    want = {e["eventId"] for e in evs}
    stored = d.events.count_documents({})
    wrong = 0
    for i in range(1, ITEMS + 1):
        mine = [e for e in evs if e["itemId"] == i]
        sm = d.item_summary.find_one({"_id": i})
        if mine and (not sm or sm["moves"] != len(mine) or sm["received_qty"] != sum(e["qty"] for e in mine if e["type"] == "STOCK_RECEIVED")):
            wrong += 1
    r = {"variant": name, "kill_at_applied": kill_at, "applied_when_killed": applied_seen, "stored_at_kill": stored_at_kill, "expected": N, "stored_final": stored,
         "missing_events": len(want - present), "duplicate_docs": stored - len(present), "items_with_wrong_summary": wrong, "items_total": ITEMS,
         "redelivered_duplicates_skipped_after_restart": s2.get("duplicates"), "final_lag": lag(group)}
    mc.drop_database(db); mc.close()
    await admin.delete_topics([topic]); await admin.close()
    print(json.dumps(r, ensure_ascii=False), flush=True)
    return r


async def main():
    res, idx = [], 0
    for name, mode, unique in VARIANTS:
        for k in KILL_AT:
            res.append(await run_one(name, mode, unique, k, idx)); idx += 1
    json.dump(res, open("results/break2_kill_resume.json", "w"), ensure_ascii=False, indent=1)


asyncio.run(main())
