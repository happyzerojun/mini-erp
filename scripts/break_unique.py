#!/usr/bin/env python3
"""망가뜨리기 1: event_id 유니크 인덱스가 없을 때 중복 이벤트를 소비하면 무엇이 깨지나, 어떻게 복구하나.
임시 토픽·DB 를 만들어 소비자를 프로세스 안에서 돌린다."""
import asyncio
import json
import random
import sys
import uuid

sys.path.insert(0, ".")
from aiokafka.admin import AIOKafkaAdminClient, NewTopic  # noqa: E402
from pymongo import AsyncMongoClient  # noqa: E402
from pymongo.errors import DuplicateKeyError, OperationFailure  # noqa: E402

from app.config import Settings  # noqa: E402
from app.consumer import EventConsumer  # noqa: E402
from app.repository import Repository  # noqa: E402
from scripts.produce_events import make_events, send  # noqa: E402

N, ITEMS, DUP = 2000, 20, 0.2
KAFKA, MONGO = "localhost:19092", "mongodb://localhost:27018/?directConnection=true"


async def main():
    topic, db = f"break1-{uuid.uuid4().hex[:6]}", f"break1_{uuid.uuid4().hex[:6]}"
    admin = AIOKafkaAdminClient(bootstrap_servers=KAFKA); await admin.start(); await admin.create_topics([NewTopic(topic, 3, 1)])
    client = AsyncMongoClient(MONGO, tz_aware=True)
    repo = Repository(client, client[db])
    await repo.ensure_indexes(unique_event_id=False)          # 유니크 인덱스를 만들지 않은 상태
    evs = make_events(N, ITEMS, seed=3)
    msgs = evs + random.Random(9).sample(evs, int(N * DUP)); random.Random(8).shuffle(msgs)
    await send(msgs, KAFKA, topic)
    c = EventConsumer(Settings(kafka_bootstrap=KAFKA, kafka_topic=topic, kafka_group=f"g-{topic}"), repo)
    await c.start()
    while c.stats.consumed < len(msgs):
        await asyncio.sleep(0.3)
    await c.stop()
    truth = {i: [e for e in evs if e["itemId"] == i] for i in range(1, ITEMS + 1)}
    stored = await repo.events.count_documents({})
    distinct = len(await repo.events.distinct("event_id"))
    bad_items = 0; inflated_moves = 0
    for i, mine in truth.items():
        s = await repo.get_summary(i)
        if s and s.moves != len(mine):
            bad_items += 1; inflated_moves += s.moves - len(mine)
    out = {"messages_sent": len(msgs), "unique_events": N, "stats": vars(c.stats) | {"running": None},
           "events_stored": stored, "distinct_event_ids": distinct, "items_with_wrong_summary": bad_items,
           "items_total": len(truth), "extra_moves_in_summaries": inflated_moves}
    try:
        await repo.events.create_index("event_id", unique=True, name="uq_event_id")
        out["create_unique_index_after"] = "ok"
    except (DuplicateKeyError, OperationFailure) as e:
        out["create_unique_index_after"] = f"실패: {type(e).__name__} code={getattr(e, 'code', None)}"
    # 복구: 같은 event_id 중 하나만 남기고 지운 뒤 유니크 인덱스를 만들고, 요약은 events 로 다시 만든다
    dups = await (await repo.events.aggregate([{"$group": {"_id": "$event_id", "ids": {"$push": "$_id"}, "n": {"$sum": 1}}}, {"$match": {"n": {"$gt": 1}}}])).to_list(None)
    extra_ids = [i for d in dups for i in d["ids"][1:]]
    await repo.events.delete_many({"_id": {"$in": extra_ids}})
    await repo.events.create_index("event_id", unique=True, name="uq_event_id")
    await repo.rebuild_summaries()
    ok = True
    for i, m in truth.items():
        if m and (await repo.get_summary(i)).moves != len(m):
            ok = False
    out["recovery"] = {"deleted_duplicate_docs": len(extra_ids), "events_after": await repo.events.count_documents({}), "summaries_match_truth": ok}
    print(json.dumps(out, ensure_ascii=False, indent=1))
    json.dump(out, open("results/break1_no_unique_index.json", "w"), ensure_ascii=False, indent=1)
    await client.drop_database(db); await client.close()
    await admin.delete_topics([topic]); await admin.close()


asyncio.run(main())
