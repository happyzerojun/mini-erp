#!/usr/bin/env python3
"""인덱스 있음/없음에서 조회 쿼리의 실행 계획과 실행 통계(explain executionStats)를 비교한다.
사용: explain.py <phase: no_index|with_index>   (no_index 는 uq_event_id 만 남기고, with_index 는 조회용 인덱스 2개를 만든다)"""
import json
import sys
from datetime import UTC, datetime

from pymongo import MongoClient

phase = sys.argv[1]
db = MongoClient("mongodb://localhost:27018/?directConnection=true", tz_aware=True)["erp_perf"]
ev = db.events
for name in ("ix_item_time", "ix_time"):
    try:
        ev.drop_index(name)
    except Exception:  # noqa: BLE001
        pass
if phase == "with_index":
    ev.create_index([("item_id", 1), ("occurred_at", -1), ("event_id", -1)], name="ix_item_time")
    ev.create_index([("occurred_at", -1), ("event_id", -1)], name="ix_time")
SORT = {"occurred_at": -1, "event_id": -1}
mid = ev.find({"item_id": 1}).sort([("occurred_at", -1), ("event_id", -1)]).skip(25000).limit(1).next()  # 품목 1 의 중간 지점
queries = {
    "Q1_item_timeline_first_page(item 1000)": {"filter": {"item_id": 1000}},
    "Q2_hot_item_keyset_page(item 1, 중간 커서)": {"filter": {"item_id": 1, "$or": [
        {"occurred_at": {"$lt": mid["occurred_at"]}}, {"occurred_at": mid["occurred_at"], "event_id": {"$lt": mid["event_id"]}}]}},
    "Q3_global_type_and_day_range": {"filter": {"type": "STOCK_SHIPPED", "occurred_at": {
        "$gte": datetime(2026, 9, 1, tzinfo=UTC), "$lt": datetime(2026, 9, 2, tzinfo=UTC)}}},
}


def stages(p, out):
    out.append(p["stage"])
    for k in ("inputStage",):
        if k in p:
            stages(p[k], out)
    for c in p.get("inputStages", []):
        stages(c, out)
    return out


res = {"phase": phase, "indexes": sorted(ev.index_information().keys()), "queries": {}}
for name, q in queries.items():
    runs = []
    for _ in range(5):
        r = db.command({"explain": {"find": "events", "filter": q["filter"], "sort": SORT, "limit": 51}, "verbosity": "executionStats"})
        es = r["executionStats"]
        runs.append({"ms": es["executionTimeMillis"], "keys": es["totalKeysExamined"], "docs": es["totalDocsExamined"], "returned": es["nReturned"]})
    last = r
    res["queries"][name] = {"plan": stages(last["queryPlanner"]["winningPlan"], []), "executionTimeMillis_5runs": [x["ms"] for x in runs],
                            "totalKeysExamined": runs[-1]["keys"], "totalDocsExamined": runs[-1]["docs"], "nReturned": runs[-1]["returned"]}
json.dump(res, open(f"results/explain_{phase}.json", "w"), ensure_ascii=False, indent=1)
for n, v in res["queries"].items():
    print(phase, n, v["plan"], "ms", v["executionTimeMillis_5runs"], "keys", v["totalKeysExamined"], "docs", v["totalDocsExamined"], "ret", v["nReturned"])
