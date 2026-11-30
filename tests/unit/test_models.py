import pytest
from pydantic import ValidationError

from app.models import StockMoved

JAVA = {"eventId": "e1", "docNo": "RC-1", "itemId": 3, "type": "STOCK_RECEIVED", "qty": 5, "balanceAfter": 5,
        "journalId": None, "occurredAt": "2026-11-30T17:00:00.123456789Z"}


def test_java_record_json_is_accepted_and_truncated_to_ms():
    e = StockMoved.model_validate(JAVA)
    assert (e.event_id, e.item_id, e.balance_after) == ("e1", 3, 5)
    assert e.occurred_at.microsecond == 123000


@pytest.mark.parametrize("patch", [{"qty": 0}, {"qty": -1}, {"type": "STOCK_LOST"}, {"itemId": 0}, {"eventId": ""},
                                   {"occurredAt": "2026-11-30T17:00:00"}])  # 시간대 없는 시각도 거절
def test_invalid_events_are_rejected(patch):
    with pytest.raises(ValidationError):
        StockMoved.model_validate({**JAVA, **patch})


def test_missing_required_field():
    bad = dict(JAVA); del bad["eventId"]
    with pytest.raises(ValidationError):
        StockMoved.model_validate(bad)
