"""DAG 공통: 연결, 알림 콜백, 품질 결과 기록."""
import logging
import os
from datetime import date

from airflow.providers.postgres.hooks.postgres import PostgresHook

DATA_DIR = os.environ.get("ERP_DATA_DIR", "/opt/airflow/data")
log = logging.getLogger(__name__)


def src() -> PostgresHook:
    return PostgresHook(postgres_conn_id="erp_src")


def mart() -> PostgresHook:
    return PostgresHook(postgres_conn_id="erp_mart")


def check_ds(ds: str) -> str:
    """SQL 에 문자열을 끼우기 전에 날짜 형식인지 확인한다."""
    return date.fromisoformat(ds).isoformat()


def record_dq(ds: str, run_id: str, name: str, passed: bool, detail: str) -> None:
    mart().run("INSERT INTO dq_result (ds, run_id, check_name, passed, detail) VALUES (%s, %s, %s, %s, %s)",
               parameters=(ds, run_id, name, passed, detail[:1000]))
    (log.info if passed else log.error)("DQ %s %s: %s", "OK" if passed else "FAIL", name, detail)


def record_alert(kind: str, dag_id: str, task_id, run_id, ds, try_number, message: str) -> None:
    """알림 대신 pipeline_alert 테이블에 남긴다(실습 환경에는 메일·메신저가 없다). 운영이라면 여기서 외부로 보낸다."""
    try:
        mart().run("INSERT INTO pipeline_alert (dag_id, task_id, run_id, ds, try_number, kind, message) VALUES (%s,%s,%s,%s,%s,%s,%s)",
                   parameters=(dag_id, task_id, run_id, ds, try_number, kind, message[:1000]))
    except Exception:  # 알림 실패가 원래 오류를 가리지 않게 한다
        log.exception("알림 기록 실패")


def on_failure(context) -> None:
    ti = context["task_instance"]
    record_alert("task_failed", ti.dag_id, ti.task_id, context.get("run_id"), context.get("ds"), ti.try_number,
                 f"{type(context.get('exception')).__name__}: {context.get('exception')}")


def on_retry(context) -> None:
    ti = context["task_instance"]
    record_alert("task_retry", ti.dag_id, ti.task_id, context.get("run_id"), context.get("ds"), ti.try_number,
                 f"재시도 예정: {context.get('exception')}")


def on_sla_miss(dag, task_list, blocking_task_list, slas, blocking_tis) -> None:
    for s in slas:
        record_alert("sla_miss", dag.dag_id, s.task_id, None, str(s.execution_date.date()), None, f"SLA {s.timestamp} 초과")
