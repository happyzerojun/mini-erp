"""SLA 알림 시연용: 1분마다 도는 DAG 의 태스크가 80초 걸리게 해서 SLA(30초)를 일부러 넘긴다."""
import time
from datetime import datetime, timedelta

from airflow.decorators import dag, task
from common import on_sla_miss


@dag(dag_id="sla_demo", schedule="* * * * *", start_date=datetime(2026, 11, 30), catchup=False, max_active_runs=3,
     sla_miss_callback=on_sla_miss, is_paused_upon_creation=True, tags=["erp", "demo"])
def sla_demo():
    @task(sla=timedelta(seconds=30))
    def slow():
        time.sleep(80)

    slow()


sla_demo()
