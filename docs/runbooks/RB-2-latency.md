# RB-2 지연 알림 (LatencyBudgetBurnPage / LatencyBudgetBurnWarn)

1. `sli:client_slow_ratio:rate1m` 이 0.30 을 넘으면 페이지 수준(0.5초 초과 비율, 버짓 5% 의 6배).
2. 구간 확인: `docker compose logs api --no-log-prefix --since 60s | jq -r '[.db_ms,.dep_ms,.latency_ms]|@tsv'` 로 `db_ms`(DB), `dep_ms`(가격 서비스), `latency_ms`(전체) 중 어느 구간이 큰지 본다.
3. trace_id 로 한 요청을 끝까지 추적한다(RB-1 3절).
4. 조치
   - `db_ms` 큼: DB 지연. 프록시 `curl -s localhost:8474/proxies/pg/toxics` 로 확인(시험 환경), 운영에서는 DB 담당에게 에스컬레이션.
   - `dep_ms` 큼: 가격 서비스 지연. 대체 응답 켜기: `PRICING_TIMEOUT=0.3 PRICING_FALLBACK=1 docker compose up -d --force-recreate api`
5. 확인: `ErrorBudgetBurnPage`, `LatencyBudgetBurnPage` resolved.
