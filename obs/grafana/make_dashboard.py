#!/usr/bin/env python3
"""Grafana 대시보드 JSON 생성기. 출력은 grafana/dashboards/mini-erp.json."""
import json
P = {"type": "prometheus", "uid": "prom"}
L = {"type": "loki", "uid": "loki"}
panels = []; pid = [0]; y = [0]
def add(title, targets, x, w, h=7, unit="short", kind="timeseries", ds=P, desc=""):
    pid[0] += 1
    panels.append({"id": pid[0], "type": kind, "title": title, "description": desc, "datasource": ds,
                   "gridPos": {"x": x, "y": y[0], "w": w, "h": h},
                   "fieldConfig": {"defaults": {"unit": unit}, "overrides": []},
                   "targets": [dict(t, datasource=ds, refId=chr(65 + i)) for i, t in enumerate(targets)]})
def row(title):
    pid[0] += 1
    panels.append({"id": pid[0], "type": "row", "title": title, "gridPos": {"x": 0, "y": y[0], "w": 24, "h": 1}, "collapsed": False})
    y[0] += 1
SEL = 'application="mini-erp"'
H = f'http_server_requests_seconds_bucket{{{SEL},uri!~"/actuator.*"}}'
C = f'http_server_requests_seconds_count{{{SEL},uri!~"/actuator.*"}}'
row("RED: 요청 수 / 오류 / 지연")
add("Rate: 초당 요청 (uri별)", [{"expr": f"sum by (uri) (rate({C}[1m]))", "legendFormat": "{{uri}}"}], 0, 8, unit="reqps")
add("Errors: 5xx 비율", [{"expr": f'(sum(rate(http_server_requests_seconds_count{{{SEL},status=~"5.."}}[1m])) or vector(0)) / sum(rate(http_server_requests_seconds_count{{{SEL}}}[1m]))', "legendFormat": "5xx 비율"}], 8, 8, unit="percentunit")
add("Duration: p50 / p95 / p99", [
    {"expr": f"histogram_quantile(0.50, sum by (le) (rate({H}[1m])))", "legendFormat": "p50"},
    {"expr": f"histogram_quantile(0.95, sum by (le) (rate({H}[1m])))", "legendFormat": "p95"},
    {"expr": f"histogram_quantile(0.99, sum by (le) (rate({H}[1m])))", "legendFormat": "p99"}], 16, 8, unit="s")
y[0] += 7
add("uri별 p95", [{"expr": f"histogram_quantile(0.95, sum by (le, uri) (rate({H}[1m])))", "legendFormat": "{{uri}}"}], 0, 12, unit="s")
add("상태 코드별 요청", [{"expr": f"sum by (status) (rate(http_server_requests_seconds_count{{{SEL}}}[1m]))", "legendFormat": "{{status}}"}], 12, 12, unit="reqps")
y[0] += 7
row("Hikari 커넥션 풀")
add("커넥션 상태", [
    {"expr": f"hikaricp_connections_active{{{SEL}}}", "legendFormat": "active"},
    {"expr": f"hikaricp_connections_idle{{{SEL}}}", "legendFormat": "idle"},
    {"expr": f"hikaricp_connections_pending{{{SEL}}}", "legendFormat": "pending(대기)"},
    {"expr": f"hikaricp_connections_max{{{SEL}}}", "legendFormat": "max"}], 0, 12)
add("커넥션 획득 시간 (평균 / 최대)", [
    {"expr": f"rate(hikaricp_connections_acquire_seconds_sum{{{SEL}}}[1m]) / rate(hikaricp_connections_acquire_seconds_count{{{SEL}}}[1m])", "legendFormat": "평균"},
    {"expr": f"hikaricp_connections_acquire_seconds_max{{{SEL}}}", "legendFormat": "최대"}], 12, 12, unit="s")
y[0] += 7
row("JVM")
add("힙 사용량", [
    {"expr": f'sum(jvm_memory_used_bytes{{{SEL},area="heap"}})', "legendFormat": "used"},
    {"expr": f'sum(jvm_memory_max_bytes{{{SEL},area="heap"}})', "legendFormat": "max"}], 0, 8, unit="bytes")
add("GC 정지 (초당 합계)", [{"expr": f"sum(rate(jvm_gc_pause_seconds_sum{{{SEL}}}[1m]))", "legendFormat": "pause"}], 8, 8, unit="s")
add("스레드 / CPU", [
    {"expr": f"jvm_threads_live_threads{{{SEL}}}", "legendFormat": "live threads"},
    {"expr": f"process_cpu_usage{{{SEL}}} * 100", "legendFormat": "process CPU %"}], 16, 8)
y[0] += 7
row("로그 (Loki)")
add("로그 레벨별 건수", [{"expr": 'sum by (level) (count_over_time({app="mini-erp"}[1m]))', "legendFormat": "{{level}}"}], 0, 8, ds=L)
add("로그 (traceId 변수로 필터)", [{"expr": '{app="mini-erp"} |= "$traceId"', "queryType": "range"}], 8, 16, h=9, kind="logs", ds=L,
    desc="상단 traceId 칸에 응답 헤더 X-Trace-Id 값을 넣으면 그 요청의 로그만 보인다.")
dash = {"uid": "mini-erp", "title": "mini-erp 관측성", "schemaVersion": 39, "version": 1, "refresh": "5s",
        "time": {"from": "now-15m", "to": "now"}, "panels": panels,
        "templating": {"list": [{"name": "traceId", "type": "textbox", "label": "traceId", "query": "", "current": {"text": "", "value": ""}}]}}
json.dump(dash, open(__import__("os").path.join(__import__("os").path.dirname(__file__), "dashboards", "mini-erp.json"), "w"), ensure_ascii=False, indent=1)
print(len(panels), "panels")
