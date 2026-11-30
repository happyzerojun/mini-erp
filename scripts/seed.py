#!/usr/bin/env python3
"""성능 시험용 가상 이벤트를 MongoDB 에 직접 넣는다(Kafka 를 거치지 않는다).
기본: 100만 건, 품목 2000개, 품목 1 에 5만 건을 몰아 둔다(깊은 페이징 시험용). 시각은 90일에 고르게."""
import argparse
import random
import time
import uuid
from datetime import UTC, datetime, timedelta

from pymongo import MongoClient

ap = argparse.ArgumentParser()
ap.add_argument("--url", default="mongodb://localhost:27018/?directConnection=true")
ap.add_argument("--db", default="erp_perf")
ap.add_argument("--count", type=int, default=1_000_000)
ap.add_argument("--items", type=int, default=2000)
a = ap.parse_args()
c = MongoClient(a.url, tz_aware=True)
db = c[a.db]
db.drop_collection("events")
db.events.create_index("event_id", unique=True, name="uq_event_id")   # 중복 방지 인덱스는 항상 있다
rnd = random.Random(42)
base = datetime(2026, 8, 1, tzinfo=UTC)
t0 = time.time()
batch = []
for n in range(a.count):
    item = 1 if n < 50_000 else rnd.randint(2, a.items)
    typ = "STOCK_RECEIVED" if rnd.random() < 0.55 else "STOCK_SHIPPED"
    batch.append({"event_id": str(uuid.UUID(int=rnd.getrandbits(128))), "doc_no": f"DOC-{n:08d}", "item_id": item, "type": typ,
                  "qty": rnd.randint(1, 20), "balance_after": rnd.randint(0, 5000), "journal_id": n + 1,
                  "occurred_at": base + timedelta(milliseconds=rnd.randint(0, 90 * 86400 * 1000)), "received_at": base})
    if len(batch) == 20_000:
        db.events.insert_many(batch, ordered=False); batch = []
if batch:
    db.events.insert_many(batch, ordered=False)
print(f"inserted {db.events.estimated_document_count()} in {time.time() - t0:.0f}s")
st = db.command("collstats", "events")
print("size MB", round(st["size"] / 1e6), "storage MB", round(st["storageSize"] / 1e6), "indexes", {k: round(v / 1e6, 1) for k, v in st["indexSizes"].items()})
