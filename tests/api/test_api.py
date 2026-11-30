"""API 계약 테스트. 저장소를 가짜로 바꿔 MongoDB 없이 HTTP 계층만 본다."""
from datetime import UTC, datetime

import httpx
import pytest
from asgi_lifespan import LifespanManager

from app import cursor
from app.main import create_app
from app.models import EventOut, EventPage, ItemSummary


class FakeRepo:
    def __init__(self):
        self.calls = []

    async def ping(self):
        return True

    async def get_summary(self, item_id):
        if item_id == 1:
            return ItemSummary(item_id=1, received_qty=10, shipped_qty=4, net_qty=6, moves=2, balance_after=6,
                               last_occurred_at=datetime(2026, 11, 1, tzinfo=UTC))

    async def list_events(self, **kw):
        self.calls.append(kw)
        if kw["cursor"]:
            cursor.decode(kw["cursor"])  # 잘못된 커서는 ValueError
        ev = EventOut(event_id="e1", doc_no="D", item_id=kw["item_id"] or 1, type="STOCK_RECEIVED", qty=1, balance_after=1,
                      occurred_at=datetime(2026, 11, 1, tzinfo=UTC))
        return EventPage(items=[ev], next_cursor="next")


@pytest.fixture
async def client():
    repo = FakeRepo()
    app = create_app(repo=repo)
    async with LifespanManager(app), httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://t") as c:
        c.repo = repo
        yield c


async def test_health(client):
    r = await client.get("/health")
    assert r.status_code == 200 and r.json() == {"status": "UP", "consumer": "off"}


async def test_summary_found_and_not_found(client):
    ok = await client.get("/items/1/summary")
    assert ok.status_code == 200 and ok.json()["net_qty"] == 6
    assert (await client.get("/items/2/summary")).status_code == 404


async def test_events_default_and_max_page_size(client):
    await client.get("/items/1/events")
    await client.get("/items/1/events?limit=100000")
    assert (await client.get("/items/1/events?limit=0")).status_code == 422   # 0 이하는 거절(예전에는 0 이 기본값 50 으로 바뀌었다)
    assert [c["limit"] for c in client.repo.calls] == [50, 200]


async def test_events_filters_are_passed(client):
    await client.get("/items/1/events?type=STOCK_SHIPPED&occurred_from=2026-11-01T00:00:00Z")
    c = client.repo.calls[-1]
    assert c["type_"] == "STOCK_SHIPPED" and c["occurred_from"].year == 2026


async def test_invalid_type_is_422_and_invalid_cursor_is_400(client):
    assert (await client.get("/items/1/events?type=NOPE")).status_code == 422
    assert (await client.get("/items/1/events?cursor=!!!")).status_code == 400
    assert (await client.get("/items/abc/summary")).status_code == 422


async def test_global_events_have_no_item_filter(client):
    r = await client.get("/events")
    assert r.status_code == 200 and client.repo.calls[-1]["item_id"] is None
