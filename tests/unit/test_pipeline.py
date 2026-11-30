from datetime import UTC, datetime

from app.repository import summary_pipeline, timeline_filter
from tests.conftest import event


def test_summary_pipeline_adds_by_type_and_never_interprets_dollar_strings():
    p = summary_pipeline(event(1, typ="STOCK_SHIPPED", qty=7, eid="$not-a-field"), datetime.now(UTC))
    s = str(p)
    assert "'$literal': '$not-a-field'" in s          # "$" 로 시작하는 ID 도 필드 경로가 아니다
    assert p[-1] == {"$unset": "_newer"}              # 임시 필드는 남기지 않는다


def test_timeline_filter_combines_filters_and_keyset():
    from app import cursor
    c = cursor.encode(datetime(2026, 11, 1, tzinfo=UTC), "ev-9")
    q = timeline_filter(7, "STOCK_SHIPPED", None, None, c)
    assert q["$and"][0] == {"item_id": 7, "type": "STOCK_SHIPPED"}
    assert q["$and"][1]["$or"][1]["event_id"] == {"$lt": "ev-9"}


def test_timeline_filter_without_args_is_empty():
    assert timeline_filter(None, None, None, None, None) == {}
