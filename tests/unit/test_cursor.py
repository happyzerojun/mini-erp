from datetime import UTC, datetime

import pytest

from app import cursor


def test_round_trip():
    ts = datetime(2026, 11, 30, 1, 2, 3, 456000, tzinfo=UTC)
    assert cursor.decode(cursor.encode(ts, "abc|def")) == (ts, "abc|def")


@pytest.mark.parametrize("bad", ["", "!!!", "YWJj", "MTIzfA"])  # 빈 값, 깨진 base64, 구분자 없음, 이벤트 ID 없음
def test_invalid_cursor_raises(bad):
    with pytest.raises(ValueError):
        cursor.decode(bad)
