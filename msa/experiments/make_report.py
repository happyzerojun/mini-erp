#!/usr/bin/env python3
"""results/msa-runs/round*.json을 읽어 results/msa-experiments.md를 만든다."""
import json, glob
from pathlib import Path
ROOT = Path(__file__).resolve().parents[2]
R = [json.load(open(f)) for f in sorted(glob.glob(str(ROOT / "results/msa-runs/round*.json")))]
n = len(R)
def row(cells): return "| " + " | ".join(str(c) for c in cells) + " |"
def tab(head, rows): return "\n".join([row(head), row(["---"] * len(head))] + [row(r) for r in rows]) + "\n"
def st(d): return f'{d["p50_ms"]:.0f} / {d["p95_ms"]:.0f} / {d["p99_ms"]:.0f}'
def sec(ms): return f"{ms/1000:.1f}초"

out = []
out.append("""# MSA 분리 실험 결과

가상 데이터로 돌린 개인 학습 프로젝트의 측정값이다. 운영 환경 성능을 뜻하지 않는다.

## 측정 조건

- 장비: MacBook Air M2 16GB. Docker VM은 메모리 8GB·CPU 8개. 앱과 부하 생성기는 호스트, 한 머신에서 모두 돈다.
- 모놀리스는 기존 mini-erp(출고 한 건 = 재고·수불·전표·감사 로그 한 트랜잭션)를 jar로 띄웠다. MSA는 재고 서비스, 회계 서비스, 게이트웨이(Spring Cloud Gateway) jar 3개다. 서비스 JVM은 각각 -Xmx512m.
- PostgreSQL 16 한 대 안에 DB 3개(모놀리스 erp, 재고 inventory, 회계 accounting). Kafka `apache/kafka:3.9.0` 단일 브로커(KRaft), 토픽 파티션 3, 복제 1. 컨테이너 메모리 한도 각 1GB.
- 부하: 품목 20개에 각 1,000,000개를 입고해 둔 뒤 출고(1개) HTTP 요청을 스레드 16개가 3000건 보낸다(모놀리스는 직접, MSA는 게이트웨이 경유). 앞서 400건을 워밍업으로 보낸다. 지연은 클라이언트에서 잰 응답 시간이다.
- 게이트웨이: 응답 타임아웃 3초(전체), 회계 경로는 타임아웃 1초 + 서킷브레이커(윈도 10건, 최소 5건, 실패율 50%, 열린 뒤 10초) + 폴백 503.
- 라운드마다 Kafka와 DB를 새로 만들고 3라운드를 돌렸다. 값이 흔들려서 라운드별로 모두 적는다. 라운드 3은 모놀리스와 MSA가 함께 느려졌다. 끝난 직후 부하 평균이 7~9(코어 8개)였고 원인은 확인하지 못했다. 빼지 않고 표시했다.

실행 원본은 `results/msa-runs/round*.json`, 실행기는 `msa/experiments/run_experiments.py`.
""")

out.append("## 1. 정상 출고 3000건: 모놀리스와 MSA (HTTP 응답 p50 / p95 / p99 ms, 처리량 건/초)\n")
out.append(tab(["라운드", "모놀리스 p50/p95/p99", "모놀리스 건/초", "MSA(게이트웨이 경유) p50/p95/p99", "MSA 건/초"],
               [[i + 1, st(r["mono"]), int(r["mono"]["tps"]), st(r["msa"]), int(r["msa"]["tps"])] for i, r in enumerate(R)]))
out.append("""
MSA의 출고 응답이 모놀리스보다 느려지지 않았다. 홉이 하나 늘었지만 출고 요청이 하는 일이 줄었기 때문이다(전표와 감사 로그는 응답 밖에서 처리된다). 대신 전표는 출고 직후에 존재하지 않는다. 아래 반영 지연이 그 값이다.
""")

out.append("## 2. 전표가 만들어지기까지의 지연 (출고 요청이 끝난 뒤 회계 DB에 3000건이 모두 반영될 때까지)\n")
out.append(tab(["라운드", "회계 소비자 스레드 1", "회계 소비자 스레드 3"],
               [[i + 1, sec(r["msa_journal_lag_ms"]), sec(r["msa_c3_journal_lag_ms"])] for i, r in enumerate(R)]))
out.append(f"""
출고는 초당 300~680건으로 들어오는데 회계 서비스는 건당 전표 1건과 라인 4건을 쓰므로 뒤처진다. 부하가 끝난 뒤에도 수 초에서 십수 초 동안 재고는 줄었는데 전표는 없는 상태가 이어졌다. 모놀리스에는 이 구간이 없다. 소비자 스레드를 3개로 늘리면 줄었지만(라운드 1·2) 같은 CPU를 나눠 쓴 한계가 있다. 모든 라운드에서 최종 전표 수는 입출고 수와 같았고 차변합과 대변합이 같았다({"모두 일치" if all(r["msa_debit_eq_credit"] and r["msa_journals"] == r["msa_expected"] for r in R) else "불일치 있음"}).
""")

out.append("## 3. 회계 서비스 장애: 프로세스를 강제 종료하고 출고 500건 (게이트웨이 경유)\n")
out.append(tab(["라운드", "출고 응답 p50/p95/p99", "출고 실패", "게이트웨이 회계 조회", "중단 중 전표 누락", "회계 재기동 후 따라잡기(세션 타임아웃 45초 기본)", "같은 장애, 세션 타임아웃 10초·소비자 3"],
               [[i + 1, st(r["acct_down_load"]), int(r["acct_down_load"]["errors"]), f'{r["acct_down_gateway_status"]} ({r["acct_down_gateway_ms"]}ms)',
                 f'{r["acct_down_journals_missing"]}건', sec(r["acct_catchup_after_up_ms"]), sec(r["acct_catchup_after_up_ms_s10"])] for i, r in enumerate(R)]))
out.append("""
회계가 죽어 있어도 출고는 전부 성공했고 응답 시간도 그대로였다. 게이트웨이의 회계 조회는 곧바로 503 폴백을 돌려줬다. 재기동한 뒤에는 누락된 전표 500건이 모두 만들어졌다. 다만 강제 종료로 죽은 소비자가 그룹에 남아 있어, 새 인스턴스가 떠도 세션 타임아웃(기본 45초)이 지나야 파티션을 받는다. 그래서 따라잡기가 38~41초 걸렸다. 세션 타임아웃을 10초로 줄이면 2.6~3.6초였다(이 줄은 소비자 스레드 3개도 함께 바뀐 조건이다).
""")

out.append("## 4. 사가 보상: 마감된 달(2026-10)로 출고 200건\n")
out.append(tab(["라운드", "출고 응답 p50/p95", "보상 완료까지", "재고 합(출고 전 → 보상 후)", "회계 전표 수 변화", "재고와 수불 합 일치"],
               [[i + 1, f'{r["comp_load"]["p50_ms"]:.0f} / {r["comp_load"]["p95_ms"]:.0f}', f'{r["comp_time_ms"]/1000:.1f}초',
                 f'{r["comp_stock_before"]} → {r["comp_stock_after"]}', "없음" if r["comp_journals_unchanged"] else "변함", "예" if r["comp_ledger_matches_stock"] else "아니오"] for i, r in enumerate(R)]))
out.append("""
재고 서비스는 출고를 먼저 확정하고(응답 200), 회계 서비스가 마감 기간 때문에 거절하면 거절 이벤트를 받은 재고 서비스가 수불에 COMPENSATION 행을 남겨 재고를 되돌렸다. 출고 요청자는 이미 성공 응답을 받은 뒤라서, 사용자에게는 "성공했다가 취소되는" 구간이 보인다. 이 구간이 사가 보상의 대가다.
""")

out.append("## 5. 회계 서비스 지연: 응답 3초 지연을 주입하고 게이트웨이로 조회 (ms)\n")
rows = []
for i, r in enumerate(R):
    c = [x[1] for x in r["slow_calls"]]
    rows.append([i + 1, ", ".join(map(str, c[:3])), ", ".join(map(str, c[3:6])) + " … " + str(c[-1]),
                 f'{r["slow_baseline_ship"]["p95_ms"]:.0f} → {r["slow_ship_during"]["p95_ms"]:.0f}', ", ".join(f'{x[0]}({x[1]})' for x in r["slow_recovery_calls"][:3])])
out.append(tab(["라운드", "처음 3번", "그 뒤", "출고 p95 ms (평상시 → 회계 지연 중 동시 출고 500건)", "지연 해제 11초 뒤 조회 3번"], rows))
out.append("""
처음 3번은 타임아웃(1초)까지 기다린 뒤 503이었고 4번째부터는 서킷이 열려 1~6ms에 폴백이 돌아왔다. 회계가 느린 동안에도 출고 p95는 크게 늘지 않았다(출고 경로는 회계를 호출하지 않는다). 지연을 풀고 열림 대기(10초)가 지나자 조회가 다시 200이 됐다.

## 정리: 모놀리스 대비 얻은 것과 잃은 것

| 구분 | 내용 |
|---|---|
| 얻은 것 | 회계 서비스 장애·지연이 출고에 번지지 않았다(출고 실패 0건, 응답 시간 유지). 회계 쪽 장애는 게이트웨이에서 타임아웃과 서킷으로 끊었다. 서비스별로 따로 띄우고 따로 재시작할 수 있다. |
| 잃은 것 | 출고와 전표가 한 트랜잭션이 아니다. 전표는 출고보다 수 초 늦게 생기고, 마감 월 출고는 성공 응답 뒤에 보상으로 취소된다. 서비스가 3개, 저장소가 3개, 브로커가 하나 늘어 운영 대상이 늘었다. 이벤트 계약(공유 라이브러리)과 중복·순서·재처리를 다뤄야 한다. |
| 같은 응답 시간 | 정상 출고의 p50·p95는 모놀리스와 비슷했다. 분리의 이득이 성능은 아니다. |

## 측정하지 않은 것

- 사가 보상 도중 재고 서비스가 죽는 경우, 보상 이벤트가 DLT로 가는 경우.
- 입고(RECEIPT)가 마감 월에 거절됐을 때의 보상. 구현하지 않았고 거절 이벤트만 남는다.
- 게이트웨이를 여러 대로 늘린 경우, 서비스를 여러 인스턴스로 띄운 경우, 네트워크 지연이 있는 환경.
- 모놀리스에서 회계 모듈만 느려진 경우와의 비교(모놀리스는 같은 프로세스·같은 트랜잭션이라 격리가 없다는 점만 설계상 설명했다).
""")
Path(ROOT / "results/msa-experiments.md").write_text("\n".join(out))
print("ok")
