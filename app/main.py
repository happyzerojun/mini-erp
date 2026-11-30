import logging
from contextlib import asynccontextmanager
from datetime import datetime

from fastapi import FastAPI, HTTPException, Query, Request
from pymongo import AsyncMongoClient

from .config import Settings
from .consumer import EventConsumer
from .models import EventPage, ItemSummary
from .repository import Repository

logging.basicConfig(level=logging.INFO)


def create_app(settings: Settings | None = None, repo: Repository | None = None) -> FastAPI:
    """repo 를 주입하면(테스트) MongoDB·Kafka 연결 없이 뜬다."""
    cfg = settings or Settings()

    @asynccontextmanager
    async def lifespan(app: FastAPI):
        client = None
        consumer = None
        if repo is None:
            client = AsyncMongoClient(cfg.mongo_url, tz_aware=True)
            app.state.repo = Repository(client, client[cfg.mongo_db])
            if cfg.ensure_indexes:
                await app.state.repo.ensure_indexes()
            if cfg.consumer_enabled:
                consumer = EventConsumer(cfg, app.state.repo)
                await consumer.start()
        else:
            app.state.repo = repo
        app.state.consumer = consumer
        yield
        if consumer:
            await consumer.stop()
        if client:
            await client.close()

    app = FastAPI(title="미니 ERP 이벤트 조회 서비스", version="0.1.0", lifespan=lifespan)
    app.state.cfg = cfg

    def page_size(limit: int | None) -> int:
        return min(limit or cfg.default_page_size, cfg.max_page_size)

    @app.get("/health")
    async def health(request: Request):
        await request.app.state.repo.ping()
        c = request.app.state.consumer
        return {"status": "UP", "consumer": "running" if c and c.stats.running else "off"}

    @app.get("/stats")
    async def stats(request: Request):
        c = request.app.state.consumer
        return vars(c.stats) if c else {}

    @app.get("/items/{item_id}/summary", response_model=ItemSummary)
    async def summary(item_id: int, request: Request):
        s = await request.app.state.repo.get_summary(item_id)
        if not s:
            raise HTTPException(404, "품목 이동 이력이 없다")
        return s

    async def events(request: Request, item_id: int | None, type_: str | None, occurred_from, occurred_to,
                     cursor, limit) -> EventPage:
        try:
            return await request.app.state.repo.list_events(
                item_id=item_id, type_=type_, occurred_from=occurred_from, occurred_to=occurred_to,
                cursor=cursor, limit=page_size(limit))
        except ValueError as e:
            raise HTTPException(400, str(e)) from e

    @app.get("/items/{item_id}/events", response_model=EventPage)
    async def item_events(item_id: int, request: Request, type: str | None = Query(None, pattern="^(STOCK_RECEIVED|STOCK_SHIPPED)$"),
                          occurred_from: datetime | None = None, occurred_to: datetime | None = None,
                          cursor: str | None = None, limit: int | None = Query(None, ge=1)):
        return await events(request, item_id, type, occurred_from, occurred_to, cursor, limit)

    @app.get("/events", response_model=EventPage)
    async def all_events(request: Request, type: str | None = Query(None, pattern="^(STOCK_RECEIVED|STOCK_SHIPPED)$"),
                         occurred_from: datetime | None = None, occurred_to: datetime | None = None,
                         cursor: str | None = None, limit: int | None = Query(None, ge=1)):
        return await events(request, None, type, occurred_from, occurred_to, cursor, limit)

    return app


app = None  # uvicorn --factory app.main:create_app 로 띄운다
