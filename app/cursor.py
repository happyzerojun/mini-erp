import base64
from datetime import UTC, datetime


def encode(occurred_at: datetime, event_id: str) -> str:
    ms = int(occurred_at.astimezone(UTC).timestamp() * 1000)
    return base64.urlsafe_b64encode(f"{ms}|{event_id}".encode()).decode().rstrip("=")


def decode(cursor: str) -> tuple[datetime, str]:
    """잘못된 커서는 ValueError. 호출한 쪽(API)이 400 으로 바꾼다."""
    try:
        raw = base64.urlsafe_b64decode(cursor + "=" * (-len(cursor) % 4)).decode()
        ms, _, event_id = raw.partition("|")
        if not event_id:
            raise ValueError
        return datetime.fromtimestamp(int(ms) / 1000, UTC), event_id
    except Exception as e:
        raise ValueError("커서 형식이 올바르지 않다") from e
