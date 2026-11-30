#!/usr/bin/env python3
"""자바 앱(StockMoved 레코드)과 같은 JSON 형식으로 이벤트를 만들어 Kafka 에 넣는다.
키는 품목 ID(같은 품목은 같은 파티션), 헤더 event-id 도 자바 앱과 같다.
--dup-rate: 그 비율만큼 이벤트를 한 번 더 보낸다. --shuffle: 전송 순서를 섞는다(순서 뒤바뀜)."""
import argparse
import asyncio
import json
import random
import uuid
from datetime import UTC, datetime, timedelta

from aiokafka import AIOKafkaProducer


def make_events(count: int, items: int, seed: int = 1, start: datetime | None = None, step_ms: int = 1000,
                id_prefix: str = "") -> list[dict]:
    rnd = random.Random(seed)
    t = start or datetime(2026, 11, 1, tzinfo=UTC)
    bal = {i: 0 for i in range(1, items + 1)}
    out = []
    for n in range(count):
        item = rnd.randint(1, items)
        typ = "STOCK_RECEIVED" if bal[item] < 5 or rnd.random() < 0.55 else "STOCK_SHIPPED"
        qty = rnd.randint(1, min(10, bal[item])) if typ == "STOCK_SHIPPED" else rnd.randint(1, 20)
        bal[item] += qty if typ == "STOCK_RECEIVED" else -qty
        t = t + timedelta(milliseconds=step_ms)
        out.append({"eventId": f"{id_prefix}{uuid.UUID(int=rnd.getrandbits(128))}", "docNo": f"{'RC' if typ == 'STOCK_RECEIVED' else 'SH'}-{n:08d}",
                    "itemId": item, "type": typ, "qty": qty, "balanceAfter": bal[item], "journalId": n + 1,
                    "occurredAt": t.strftime("%Y-%m-%dT%H:%M:%S.") + f"{t.microsecond:06d}Z"})
    return out


async def send(events: list[dict], bootstrap: str, topic: str) -> None:
    p = AIOKafkaProducer(bootstrap_servers=bootstrap, acks="all", linger_ms=20)
    await p.start()
    try:
        futs = []
        for e in events:
            futs.append(await p.send(topic, json.dumps(e).encode(), key=str(e["itemId"]).encode(),
                                     headers=[("event-id", e["eventId"].encode())]))
        await asyncio.gather(*futs)
    finally:
        await p.stop()


if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("--count", type=int, default=1000)
    ap.add_argument("--items", type=int, default=20)
    ap.add_argument("--seed", type=int, default=1)
    ap.add_argument("--dup-rate", type=float, default=0.0)
    ap.add_argument("--shuffle", action="store_true")
    ap.add_argument("--bootstrap", default="localhost:19092")
    ap.add_argument("--topic", default="erp.stock.events")
    a = ap.parse_args()
    evs = make_events(a.count, a.items, a.seed)
    to_send = list(evs)
    rnd = random.Random(a.seed + 1)
    to_send += rnd.sample(evs, int(len(evs) * a.dup_rate))
    if a.shuffle:
        rnd.shuffle(to_send)
    asyncio.run(send(to_send, a.bootstrap, a.topic))
    print(f"sent {len(to_send)} messages ({len(evs)} unique events)")
