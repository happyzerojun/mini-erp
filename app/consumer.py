import asyncio
import contextlib
import json
import logging
from dataclasses import dataclass, field

from aiokafka import AIOKafkaConsumer
from pydantic import ValidationError

from .config import Settings
from .models import StockMoved
from .repository import Repository

log = logging.getLogger("consumer")


@dataclass
class Stats:
    consumed: int = 0
    applied: int = 0
    duplicates: int = 0
    invalid: int = 0
    retries: int = 0
    running: bool = False
    last_error: str | None = field(default=None)


class EventConsumer:
    """Kafka 이벤트를 읽어 MongoDB 읽기 모델에 반영한다.
    기본(after): 한 배치를 모두 반영한 뒤 오프셋을 커밋한다. 반영 후 커밋 전에 죽으면 같은 이벤트를 다시 받지만
    event_id 유니크 인덱스가 걸러서 중복 반영은 없다(at-least-once + 멱등)."""

    def __init__(self, settings: Settings, repo: Repository):
        self.s = settings
        self.repo = repo
        self.stats = Stats()
        self._task: asyncio.Task | None = None
        self._consumer: AIOKafkaConsumer | None = None

    async def start(self) -> None:
        self._consumer = AIOKafkaConsumer(
            self.s.kafka_topic, bootstrap_servers=self.s.kafka_bootstrap, group_id=self.s.kafka_group,
            enable_auto_commit=False, auto_offset_reset="earliest", max_poll_records=200)
        await self._consumer.start()
        self.stats.running = True
        self._task = asyncio.create_task(self._run())

    async def stop(self) -> None:
        self.stats.running = False
        if self._task:
            self._task.cancel()
            with contextlib.suppress(asyncio.CancelledError, Exception):
                await self._task
        if self._consumer:
            await self._consumer.stop()

    async def _handle(self, msg) -> None:
        self.stats.consumed += 1
        try:
            ev = StockMoved.model_validate(json.loads(msg.value))
        except (ValueError, ValidationError) as e:
            self.stats.invalid += 1
            await self.repo.dead_letter(msg.value or b"", str(e)[:300], msg.partition, msg.offset)
            return
        delay = 0.2
        while True:  # 일시적 DB 오류는 같은 메시지를 다시 시도한다. 커밋은 하지 않았으므로 유실되지 않는다.
            try:
                if await self.repo.apply_event(ev):
                    self.stats.applied += 1
                else:
                    self.stats.duplicates += 1
                return
            except Exception as e:  # noqa: BLE001
                self.stats.retries += 1
                self.stats.last_error = repr(e)[:200]
                log.warning("반영 실패, 재시도: %s", e)
                await asyncio.sleep(delay)
                delay = min(delay * 2, 5)

    async def _run(self) -> None:
        assert self._consumer
        while True:
            batches = await self._consumer.getmany(timeout_ms=500)
            msgs = [m for ms in batches.values() for m in ms]
            if not msgs:
                continue
            if self.s.commit_mode == "before":
                await self._consumer.commit()  # 실험용: 반영 전에 커밋하면 이 사이에 죽을 때 유실된다
            for m in msgs:
                await self._handle(m)
            if self.s.commit_mode != "before":
                await self._consumer.commit()
