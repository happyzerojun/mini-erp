from datetime import UTC, datetime
from typing import Any

from pymongo import DESCENDING, AsyncMongoClient
from pymongo.asynchronous.database import AsyncDatabase
from pymongo.errors import DuplicateKeyError

from . import cursor as cur
from .models import EventOut, EventPage, ItemSummary, StockMoved

EPOCH = datetime(1970, 1, 1, tzinfo=UTC)
TIMELINE_SORT = [("occurred_at", DESCENDING), ("event_id", DESCENDING)]


def lit(v: Any) -> dict:
    """문자열이 "$" 로 시작해도 필드 경로로 해석되지 않게 리터럴로 감싼다."""
    return {"$literal": v}


def summary_pipeline(ev: StockMoved, now: datetime) -> list[dict]:
    """품목 요약을 한 번의 갱신으로 반영하는 집계 파이프라인.
    합계는 더하기라 이벤트 순서와 무관하고, 최신 잔고는 occurred_at(같으면 event_id)이 가장 큰 이벤트 것을 쓴다."""
    received = ev.qty if ev.type == "STOCK_RECEIVED" else 0
    shipped = ev.qty if ev.type == "STOCK_SHIPPED" else 0
    last = {"$ifNull": ["$last_occurred_at", EPOCH]}
    return [
        {"$set": {
            "received_qty": {"$add": [{"$ifNull": ["$received_qty", 0]}, received]},
            "shipped_qty": {"$add": [{"$ifNull": ["$shipped_qty", 0]}, shipped]},
            "moves": {"$add": [{"$ifNull": ["$moves", 0]}, 1]},
            "_newer": {"$or": [
                {"$gt": [lit(ev.occurred_at), last]},
                {"$and": [{"$eq": [lit(ev.occurred_at), last]},
                          {"$gt": [lit(ev.event_id), {"$ifNull": ["$last_event_id", lit("")]}]}]},
            ]},
        }},
        {"$set": {
            "balance_after": {"$cond": ["$_newer", ev.balance_after, {"$ifNull": ["$balance_after", ev.balance_after]}]},
            "last_occurred_at": {"$cond": ["$_newer", lit(ev.occurred_at), "$last_occurred_at"]},
            "last_event_id": {"$cond": ["$_newer", lit(ev.event_id), "$last_event_id"]},
            "updated_at": lit(now),
        }},
        {"$unset": "_newer"},
    ]


def timeline_filter(item_id: int | None, type_: str | None, occurred_from: datetime | None,
                    occurred_to: datetime | None, cursor: str | None) -> dict:
    q: dict[str, Any] = {}
    if item_id is not None:
        q["item_id"] = item_id
    if type_:
        q["type"] = type_
    rng: dict[str, Any] = {}
    if occurred_from:
        rng["$gte"] = occurred_from
    if occurred_to:
        rng["$lt"] = occurred_to
    if rng:
        q["occurred_at"] = rng
    if cursor:
        ts, eid = cur.decode(cursor)
        keyset = {"$or": [{"occurred_at": {"$lt": ts}}, {"occurred_at": ts, "event_id": {"$lt": eid}}]}
        q = {"$and": [q, keyset]} if q else keyset
    return q


class Repository:
    def __init__(self, client: AsyncMongoClient, db: AsyncDatabase):
        self.client = client
        self.db = db
        self.events = db["events"]
        self.summaries = db["item_summary"]
        self.dead = db["dead_letters"]

    async def ensure_indexes(self, unique_event_id: bool = True) -> None:
        if unique_event_id:
            await self.events.create_index("event_id", unique=True, name="uq_event_id")
        # 품목 타임라인: 품목 하나를 최신순 keyset 으로 넘긴다
        await self.events.create_index([("item_id", 1), ("occurred_at", -1), ("event_id", -1)], name="ix_item_time")
        # 전체 타임라인과 기간 필터
        await self.events.create_index([("occurred_at", -1), ("event_id", -1)], name="ix_time")

    async def apply_event(self, ev: StockMoved) -> bool:
        """이벤트 기록과 품목 요약 갱신을 한 트랜잭션으로 반영한다. 이미 처리한 이벤트면 False."""
        now = datetime.now(UTC)
        doc = {"event_id": ev.event_id, "doc_no": ev.doc_no, "item_id": ev.item_id, "type": ev.type, "qty": ev.qty,
               "balance_after": ev.balance_after, "journal_id": ev.journal_id, "occurred_at": ev.occurred_at,
               "received_at": now}

        async def txn(session):
            await self.events.insert_one(doc, session=session)
            await self.summaries.update_one({"_id": ev.item_id}, summary_pipeline(ev, now), upsert=True, session=session)

        async with self.client.start_session() as s:
            try:
                await s.with_transaction(txn)
            except DuplicateKeyError:
                return False
        return True

    async def rebuild_summaries(self) -> int:
        """events 컬렉션에서 품목 요약을 처음부터 다시 만든다(요약이 어긋났을 때 복구용). 반환: 품목 수"""
        cur_ = await self.events.aggregate([
            {"$sort": {"occurred_at": -1, "event_id": -1}},
            {"$group": {"_id": "$item_id",
                        "received_qty": {"$sum": {"$cond": [{"$eq": ["$type", "STOCK_RECEIVED"]}, "$qty", 0]}},
                        "shipped_qty": {"$sum": {"$cond": [{"$eq": ["$type", "STOCK_SHIPPED"]}, "$qty", 0]}},
                        "moves": {"$sum": 1}, "balance_after": {"$first": "$balance_after"},
                        "last_occurred_at": {"$first": "$occurred_at"}, "last_event_id": {"$first": "$event_id"}}},
            {"$set": {"updated_at": "$$NOW"}},
            {"$merge": {"into": self.summaries.name, "whenMatched": "replace", "whenNotMatched": "insert"}},
        ])
        await cur_.to_list(None)
        return await self.summaries.count_documents({})

    async def dead_letter(self, raw: bytes, reason: str, partition: int, offset: int) -> None:
        await self.dead.insert_one({"raw": raw.decode(errors="replace")[:4000], "reason": reason, "partition": partition,
                                    "offset": offset, "at": datetime.now(UTC)})

    async def get_summary(self, item_id: int) -> ItemSummary | None:
        d = await self.summaries.find_one({"_id": item_id})
        if not d:
            return None
        return ItemSummary(item_id=d["_id"], received_qty=d["received_qty"], shipped_qty=d["shipped_qty"],
                           net_qty=d["received_qty"] - d["shipped_qty"], moves=d["moves"], balance_after=d["balance_after"],
                           last_occurred_at=d["last_occurred_at"].replace(tzinfo=UTC))

    async def list_events(self, *, item_id: int | None, type_: str | None, occurred_from: datetime | None,
                          occurred_to: datetime | None, cursor: str | None, limit: int) -> EventPage:
        q = timeline_filter(item_id, type_, occurred_from, occurred_to, cursor)
        docs = await self.events.find(q, projection={"_id": 0, "received_at": 0}).sort(TIMELINE_SORT).limit(limit + 1).to_list(limit + 1)
        page = docs[:limit]
        items = [EventOut(**{**d, "occurred_at": d["occurred_at"].replace(tzinfo=UTC)}) for d in page]
        nxt = cur.encode(items[-1].occurred_at, items[-1].event_id) if len(docs) > limit and items else None
        return EventPage(items=items, next_cursor=nxt)

    async def ping(self) -> bool:
        await self.db.command("ping")
        return True
