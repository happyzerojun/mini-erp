"""조회 API 부하 시험. 품목 타임라인 첫 페이지 60%, 핫 품목 keyset 다음 페이지 20%, 전체 타임라인(유형+하루 범위) 20%."""
import random

from locust import HttpUser, between, task


class QueryUser(HttpUser):
    wait_time = between(0, 0)

    def on_start(self):
        r = self.client.get("/items/1/events?limit=50", name="warm")
        self.hot_cursor = r.json().get("next_cursor")

    @task(6)
    def item_timeline(self):
        self.client.get(f"/items/{random.randint(2, 2000)}/events?limit=50", name="GET /items/{id}/events (first page)")

    @task(2)
    def hot_item_next_page(self):
        self.client.get(f"/items/1/events?limit=50&cursor={self.hot_cursor}", name="GET /items/1/events (keyset page)")

    @task(2)
    def global_filtered(self):
        d = random.randint(1, 80)
        self.client.get(f"/events?limit=50&type=STOCK_SHIPPED&occurred_from=2026-08-{d % 28 + 1:02d}T00:00:00Z&occurred_to=2026-08-{d % 28 + 1:02d}T23:59:59Z",
                        name="GET /events (type+day)")
