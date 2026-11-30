from datetime import UTC, datetime
from typing import Literal

from pydantic import AwareDatetime, BaseModel, ConfigDict, Field, field_validator


def _to_ms(dt: datetime) -> datetime:
    """MongoDB 는 밀리초까지만 저장한다. 비교·커서가 어긋나지 않게 처음부터 밀리초로 맞춘다."""
    dt = dt.astimezone(UTC)
    return dt.replace(microsecond=dt.microsecond // 1000 * 1000)


class StockMoved(BaseModel):
    """Kafka 로 들어오는 재고 이동 이벤트. 자바 앱(StockMoved 레코드)의 JSON 형식을 그대로 받는다."""

    model_config = ConfigDict(populate_by_name=True, extra="ignore")

    event_id: str = Field(alias="eventId", min_length=1, max_length=64)
    doc_no: str = Field(alias="docNo", max_length=64)
    item_id: int = Field(alias="itemId", ge=1)
    type: Literal["STOCK_RECEIVED", "STOCK_SHIPPED"]
    qty: int = Field(gt=0)
    balance_after: int = Field(alias="balanceAfter")
    journal_id: int | None = Field(default=None, alias="journalId")
    occurred_at: AwareDatetime = Field(alias="occurredAt")

    @field_validator("occurred_at")
    @classmethod
    def _ms(cls, v: datetime) -> datetime:
        return _to_ms(v)


class EventOut(BaseModel):
    event_id: str
    doc_no: str
    item_id: int
    type: str
    qty: int
    balance_after: int
    journal_id: int | None = None
    occurred_at: datetime


class EventPage(BaseModel):
    items: list[EventOut]
    next_cursor: str | None = None


class ItemSummary(BaseModel):
    item_id: int
    received_qty: int
    shipped_qty: int
    net_qty: int
    moves: int
    balance_after: int
    last_occurred_at: datetime
