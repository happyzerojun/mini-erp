"""실제 MongoDB(레플리카 셋) 통합 테스트: 멱등, 동시성, 순서 뒤바뀜, keyset 페이징."""
import asyncio
import random

import pytest

from app.models import StockMoved
from tests.conftest import event

pytestmark = pytest.mark.integration


async def test_apply_is_idempotent(repo):
    e = event(1, qty=5)
    assert await repo.apply_event(e) is True
    assert await repo.apply_event(e) is False
    assert await repo.events.count_documents({}) == 1
    s = await repo.get_summary(1)
    assert (s.moves, s.received_qty) == (1, 5)


async def test_unique_index_exists(repo):
    idx = await repo.events.index_information()
    assert idx["uq_event_id"]["unique"] is True


async def test_concurrent_identical_events_apply_exactly_once(repo):
    e = event(1, qty=3)
    results = await asyncio.gather(*[repo.apply_event(e) for _ in range(20)])
    assert results.count(True) == 1
    assert await repo.events.count_documents({}) == 1
    assert (await repo.get_summary(1)).moves == 1


async def test_out_of_order_events_give_same_summary(repo):
    evs = []
    bal = 0
    for n in range(1, 41):
        typ = "STOCK_RECEIVED" if n % 3 else "STOCK_SHIPPED"
        qty = n % 7 + 1
        bal += qty if typ == "STOCK_RECEIVED" else -qty
        evs.append(event(n, item=1, typ=typ, qty=qty, bal=bal))
    for e in evs:
        await repo.apply_event(e)
    in_order = await repo.get_summary(1)
    # 같은 이벤트를 섞어서 다른 품목 번호로 다시 넣는다(품목만 다르고 순서·내용은 같다)
    shuffled = list(evs); random.Random(7).shuffle(shuffled)
    for e in shuffled:
        d = e.model_dump(); d["item_id"] = 2; d["event_id"] = e.event_id + "-b"
        await repo.apply_event(StockMoved.model_validate({**{k: d[k] for k in d}, "eventId": d["event_id"], "itemId": 2,
                                                          "docNo": d["doc_no"], "balanceAfter": d["balance_after"],
                                                          "journalId": d["journal_id"], "occurredAt": d["occurred_at"]}))
    shuffled_summary = await repo.get_summary(2)
    assert (shuffled_summary.received_qty, shuffled_summary.shipped_qty, shuffled_summary.moves) == \
           (in_order.received_qty, in_order.shipped_qty, in_order.moves)
    assert shuffled_summary.balance_after == in_order.balance_after   # 마지막 시각 이벤트의 잔고


async def test_keyset_pagination_covers_every_event_once_even_with_equal_timestamps(repo):
    # 100개씩 같은 시각을 공유하는 이벤트 500개: 시각만으로는 순서를 못 정하므로 event_id 가 보조 키다
    for n in range(500):
        await repo.apply_event(event(n, item=1, qty=1, ts=f"2026-11-01T00:00:{n // 100:02d}.000Z", eid=f"ev-{n:04d}"))
    seen, cursor, pages = [], None, 0
    while True:
        page = await repo.list_events(item_id=1, type_=None, occurred_from=None, occurred_to=None, cursor=cursor, limit=37)
        seen += [e.event_id for e in page.items]
        pages += 1
        cursor = page.next_cursor
        if not cursor:
            break
    assert len(seen) == 500 and len(set(seen)) == 500
    keys = [(e.occurred_at, e.event_id) for e in [x for x in (await repo.list_events(item_id=1, type_=None, occurred_from=None, occurred_to=None, cursor=None, limit=200)).items]]
    assert keys == sorted(keys, reverse=True)
    assert pages == 14


async def test_filters(repo):
    for n in range(1, 21):
        await repo.apply_event(event(n, item=1 + n % 2, typ="STOCK_SHIPPED" if n % 4 == 0 else "STOCK_RECEIVED", qty=1,
                                     ts=f"2026-11-0{1 + n // 10}T00:00:{n:02d}Z"))
    all_item1 = await repo.list_events(item_id=1, type_=None, occurred_from=None, occurred_to=None, cursor=None, limit=200)
    assert all(e.item_id == 1 for e in all_item1.items) and len(all_item1.items) == 10
    shipped = await repo.list_events(item_id=None, type_="STOCK_SHIPPED", occurred_from=None, occurred_to=None, cursor=None, limit=200)
    assert len(shipped.items) == 5 and all(e.type == "STOCK_SHIPPED" for e in shipped.items)


async def test_rebuild_summaries_matches_incremental(repo):
    for n in range(1, 31):
        await repo.apply_event(event(n, item=1 + n % 3, typ="STOCK_SHIPPED" if n % 5 == 0 else "STOCK_RECEIVED", qty=n % 4 + 1, bal=n))
    before = [(await repo.get_summary(i)).model_dump() for i in (1, 2, 3)]
    await repo.summaries.delete_many({})
    assert await repo.rebuild_summaries() == 3
    assert [(await repo.get_summary(i)).model_dump() for i in (1, 2, 3)] == before
