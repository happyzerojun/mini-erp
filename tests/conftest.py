import os
import uuid

import pytest
from pymongo import AsyncMongoClient

from app.repository import Repository

MONGO_URL = os.environ.get("MONGO_URL", "mongodb://localhost:27018/?directConnection=true")
KAFKA = os.environ.get("KAFKA_BOOTSTRAP", "localhost:19092")


@pytest.fixture
async def repo():
    """실제 MongoDB(단일 노드 레플리카 셋)에 테스트마다 새 DB 를 만든다. 접속이 안 되면 건너뛴다."""
    client = AsyncMongoClient(MONGO_URL, tz_aware=True, serverSelectionTimeoutMS=2000)
    try:
        await client.admin.command("ping")
    except Exception:  # noqa: BLE001
        await client.close()
        pytest.skip("MongoDB 에 접속할 수 없다(infra/docker-compose.yml 을 먼저 올린다)")
    name = f"pyq_test_{uuid.uuid4().hex[:8]}"
    r = Repository(client, client[name])
    await r.ensure_indexes()
    yield r
    await client.drop_database(name)
    await client.close()


def event(n: int, item: int = 1, typ: str = "STOCK_RECEIVED", qty: int = 5, bal: int | None = None, ts: str | None = None, eid: str | None = None):
    from app.models import StockMoved
    return StockMoved.model_validate({
        "eventId": eid or f"ev-{n:06d}", "docNo": f"DOC-{n}", "itemId": item, "type": typ, "qty": qty,
        "balanceAfter": bal if bal is not None else qty, "journalId": n,
        "occurredAt": ts or f"2026-11-01T00:00:{n % 60:02d}.{n // 60 % 1000:03d}Z"})
