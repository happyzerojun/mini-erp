# incident: 장애 대응 한 사이클 실습 환경

시험 환경이다. 실제 서비스 운영이 아니다. AI와 함께 작성한 코드다. 설명과 실측은 [docs/INCIDENT-RESPONSE.md](../docs/INCIDENT-RESPONSE.md).

구성: api(FastAPI, 구조화 로그 trace_id), pricing(의존 서비스), postgres, toxiproxy(장애 주입), loadgen(클라이언트 SLI), Prometheus, Alertmanager, sink(웹훅 수신기).

```bash
docker compose up -d --build
python3 -c "import sys; sys.path.insert(0,'scripts'); import lab; lab.setup_proxies()"   # 프록시 생성(최초 1회)

scripts/run_all.sh E1 E2a E2b E3 OC1 OC2 QA QB QC QE E4a E4b B1a B1b B1c B2a B2b   # 약 90분, Docker 한 번에 한 작업
```

- E1~E4: 카오스 실험, OC1·OC2: 온콜 시나리오, QA·QB·QC·QE: 알림 품질, B1·B2: 망가뜨리기
- 알림 규칙: `prometheus/rules/alerts.yml`(번 레이트, 임계값 비교, Watchdog), `memory.yml`(포스트모템 PM-2 액션, E4b 이후의 상태. E4a 를 다시 하려면 `memory.yml.off` 로 이름을 바꾸고 Prometheus 를 리로드한다)
- 런북: `../docs/runbooks/`, 포스트모템: `../docs/postmortems/`
- 결과 JSON: `results/`. `prelim_before_baseline_fix/` 는 기준선 보강 전 1차 실행(오염 있음)이다.
- 부하 생성기는 20 req/s. SLO 창은 실제 값의 1/60 이다.
