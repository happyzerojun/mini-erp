#!/usr/bin/env python3
"""소비 처리량: 토픽에 쌓아 둔 메시지(중복 20%, 순서 섞음)를 소비자가 따라잡는 데 걸린 시간. 3회 반복."""
import asyncio
import json
import os
import random
import subprocess
import sys
import time
import urllib.request
import uuid

sys.path.insert(0, ".")
from aiokafka.admin import AIOKafkaAdminClient, NewTopic  # noqa: E402
from pymongo import MongoClient  # noqa: E402

from scripts.produce_events import make_events, send  # noqa: E402

KAFKA, MONGO, N = "localhost:19092", "mongodb://localhost:27018/?directConnection=true", 20000


async def once(i):
    tag = uuid.uuid4().hex[:6]; topic, db, port = f"tp-{tag}", f"tp_{tag}", 18700 + i
    admin = AIOKafkaAdminClient(bootstrap_servers=KAFKA); await admin.start(); await admin.create_topics([NewTopic(topic, 3, 1)])
    evs = make_events(N, 200, seed=30 + i)
    msgs = evs + random.Random(i).sample(evs, N // 5); random.Random(i + 9).shuffle(msgs)
    await send(msgs, KAFKA, topic)
    env = {**os.environ, "KAFKA_TOPIC": topic, "KAFKA_GROUP": f"g-{tag}", "MONGO_DB": db}
    p = subprocess.Popen([sys.executable, "-m", "uvicorn", "--factory", "app.main:create_app", "--port", str(port), "--log-level", "warning"], env=env)
    t0 = time.time(); s = {}
    while time.time() - t0 < 180:
        try:
            s = json.loads(urllib.request.urlopen(f"http://localhost:{port}/stats", timeout=1).read())
            if s["consumed"] >= len(msgs):
                break
        except Exception:  # noqa: BLE001
            pass
        time.sleep(0.2)
    el = time.time() - t0
    p.terminate(); p.wait()
    mc = MongoClient(MONGO); stored = mc[db].events.count_documents({}); mc.drop_database(db)
    await admin.delete_topics([topic]); await admin.close()
    return {"messages": len(msgs), "seconds_from_process_start": round(el, 1), "msgs_per_s": round(len(msgs) / el), "applied": s.get("applied"),
            "duplicates": s.get("duplicates"), "stored": stored}


async def main():
    res = [await once(i) for i in range(3)]
    print(json.dumps(res, ensure_ascii=False, indent=1))
    json.dump(res, open("results/throughput.json", "w"), ensure_ascii=False, indent=1)

asyncio.run(main())
