"""실제 Kafka + MongoDB: 중복·순서 뒤바뀜·깨진 메시지를 섞어 넣고 읽기 모델이 맞는지 본다."""
import asyncio
import json
import random
import uuid

import pytest
from aiokafka.admin import AIOKafkaAdminClient, NewTopic

from app.config import Settings
from app.consumer import EventConsumer
from scripts.produce_events import make_events, send
from tests.conftest import KAFKA

pytestmark = [pytest.mark.integration, pytest.mark.kafka]


async def test_duplicates_out_of_order_and_garbage(repo):
    topic = f"pyq-test-{uuid.uuid4().hex[:8]}"
    admin = AIOKafkaAdminClient(bootstrap_servers=KAFKA)
    try:
        await admin.start()
        await admin.create_topics([NewTopic(topic, 3, 1)])
    except Exception:  # noqa: BLE001
        pytest.skip("Kafka 에 접속할 수 없다")
    evs = make_events(200, 6, seed=11)
    msgs = evs + random.Random(5).sample(evs, 20)           # 중복 20건
    random.Random(6).shuffle(msgs)                          # 순서 뒤바뀜
    await send(msgs, KAFKA, topic)
    from aiokafka import AIOKafkaProducer
    p = AIOKafkaProducer(bootstrap_servers=KAFKA); await p.start()
    await p.send_and_wait(topic, b"not json", key=b"1")     # 깨진 메시지 2건
    await p.send_and_wait(topic, json.dumps({"eventId": "x", "itemId": 1, "type": "STOCK_RECEIVED", "qty": -3}).encode(), key=b"1")
    await p.stop()

    c = EventConsumer(Settings(kafka_bootstrap=KAFKA, kafka_topic=topic, kafka_group=f"g-{topic}"), repo)
    await c.start()
    try:
        for _ in range(100):
            if c.stats.consumed >= 222:
                break
            await asyncio.sleep(0.2)
    finally:
        await c.stop()
        await admin.delete_topics([topic]); await admin.close()

    assert (c.stats.consumed, c.stats.applied, c.stats.duplicates, c.stats.invalid) == (222, 200, 20, 2)
    assert await repo.events.count_documents({}) == 200
    assert await repo.dead.count_documents({}) == 2
    # 읽기 모델 합계가 이벤트 원본 합계와 같다
    for item in range(1, 7):
        mine = [e for e in evs if e["itemId"] == item]
        s = await repo.get_summary(item)
        assert s.moves == len(mine)
        assert s.received_qty == sum(e["qty"] for e in mine if e["type"] == "STOCK_RECEIVED")
        assert s.balance_after == mine[-1]["balanceAfter"]
