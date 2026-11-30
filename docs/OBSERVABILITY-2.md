# 관측성 2단계: 지표·구조화 로그·슬로 쿼리 튜닝·알림 검증

가상 데이터로 만든 학습용 미니 ERP에 Prometheus·Grafana·Loki를 붙이고, 슬로 쿼리 세 개를 일부러 만들어 `pg_stat_statements`와 `EXPLAIN (ANALYZE, BUFFERS)`로 원인을 찾아 고친 기록이다. 알림 규칙 두 개는 장애를 주입해 실제로 울리는지 확인했다. 숫자는 모두 `results/observability-2/`의 파일에서 가져왔다. 원인을 확인하지 못한 것은 "원인 미확인"으로 적었다.

환경: 맥(Apple Silicon, 메모리 16GB), Java 21, Spring Boot 3.5.16, PostgreSQL 16, Prometheus 2.55.1, Grafana 11.3.0, Loki 3.2.1, Promtail 3.2.1, Alertmanager 0.27.0. 앱은 호스트에서 `java -jar`로, 나머지는 Docker 컨테이너로 띄웠다(`obs/docker-compose.yml`). 부하는 직접 만든 파이썬 스크립트(`obs/scripts/load.py`)라 절대 처리량은 클라이언트 한계가 섞여 있을 수 있다. 같은 스크립트로 전후를 비교했다.

## 1주차: 요구사항 · 구성 · 지표 · 로그

### 요구사항

| 코드 | 요구 | 확인 방법 |
|---|---|---|
| O1 | RED(요청 수, 오류, 지연) 지표를 uri별로 본다 | 대시보드 패널, Prometheus 쿼리 |
| O2 | Hikari 풀(사용, 대기, 획득 시간)과 JVM(힙, GC, 스레드, CPU)을 본다 | 대시보드 패널 |
| O3 | 로그를 JSON으로 남기고 요청 하나를 traceId로 끝까지 따라간다 | 응답 헤더 `X-Trace-Id` → Loki 검색 |
| O4 | 장애가 나면 알림이 울리고 해소되면 해소 알림이 온다 | 장애 주입 2종 |
| O5 | 슬로 쿼리를 도구로 찾아 원인을 설명하고 전후를 숫자로 비교한다 | pg_stat_statements, EXPLAIN |

### 아키텍처

```
앱(호스트 18480) ─ /actuator/prometheus ─▶ Prometheus(19090) ─ 규칙 평가 ─▶ Alertmanager(19093) ─▶ 웹훅(19999)
   │ logs/mini-erp.json (logstash JSON, traceId/spanId)                          
   └──▶ Promtail ─▶ Loki(13100) ──┐
Postgres 16(15442, pg_stat_statements) ─ 앱의 JDBC                Grafana(13000) = Prometheus + Loki
```

- 지표: 기존 Micrometer에 `http.server.requests` 히스토그램이 켜져 있었다. Hikari·JVM 지표는 기본 제공이다. 새로 만든 것은 대시보드(`obs/grafana/make_dashboard.py`가 JSON을 생성, 패널 16개)다.
- 로그: Boot 3.5의 구조화 로그(`logging.structured.format.file: logstash`)로 파일에 JSON을 남긴다. traceId는 `micrometer-tracing-bridge-brave`가 MDC에 넣는다. 응답 헤더 `X-Trace-Id`를 돌려주는 필터(`TraceIdHeaderFilter`)를 추가했다. 이 필터는 상태 400 이상이거나 100ms 이상 걸린 요청만 한 줄(메서드, 경로, 상태, ms)로 남긴다. 모든 요청을 INFO로 남기면 부하 때 로그가 초당 천 줄이 되어서다.

### 대안 비교

| 결정 | 고른 것 | 안 고른 것과 이유 |
|---|---|---|
| 로그 저장 | Loki + Promtail | Elasticsearch는 앞서 검색 프로젝트에서 1GB 힙으로 돌려 봤고 동작은 안정적이었다. 이번에는 로그를 지표와 같은 Grafana 화면에서 `traceId`로 바로 찾는 것이 목적이라 Loki로 했다. 구동 중 컨테이너 메모리는 Loki 135MiB, Promtail 73MiB이다(`docker stats`, 부하 후 한 시점). ES와 로그 검색 성능을 비교한 수치는 없다. |
| 로그 수집 방식 | 앱이 파일에 쓰고 Promtail이 읽음 | stdout을 Docker 로그 드라이버로 수집하는 방식은 플러그인 설치와 Docker 소켓 접근이 필요하다. |
| 트레이스 | traceId만 로그에 (Zipkin/Tempo 없음) | 스팬 저장소까지 올리면 컨테이너가 하나 더 필요하다. 이번 목적은 로그 상관관계다. |
| 알림 | Prometheus 규칙 + Alertmanager + 웹훅 | Grafana 알림도 가능하다. 규칙을 파일로 버전 관리하기 쉬운 쪽을 골랐다. |
| 앱 실행 | 호스트 | 컨테이너 이미지를 다시 빌드하지 않고 바로 반복하려고. |

### 실측

- 수집 확인: 대시보드의 모든 지표 쿼리가 데이터를 돌려준다(Errors 패널은 5xx가 없을 때 0으로 나오도록 `or vector(0)`를 넣었다). Prometheus 시계열 2,047개(`headStats.numSeries`).
- 추적 확인: 응답 헤더의 traceId로 Loki를 검색해 같은 요청의 로그 줄을 찾았다(`results/observability-2/loki_trace_lookup.txt`).
- 기준 부하(혼합 읽기 70%, 출고 20%, 입고 10%, 8스레드, 40초): 1,310 req/s, p95 17.5ms, 전부 200. 파이썬 클라이언트가 한계일 수 있다.

### 막힌 점과 해결

- 첫 로그에는 요청 단위 줄이 없어서 traceId 검색이 비어 있었다. 필터에서 느리거나 실패한 요청을 로그로 남기게 했다.
- Docker가 샌드박스 안에서 막혀 Docker·Maven 명령은 샌드박스 밖에서 실행했다.

### 얻은 점

지표는 "어디가 느린가"를, 로그는 "왜"를 알려 준다. 둘을 traceId 하나로 이으면 알림 → 대시보드 → 로그 순서로 좁혀 갈 수 있다.

### 면접 꼬리질문

1. RED가 무엇인가? → 요청 수(Rate), 오류(Errors), 지연(Duration). 서비스 관점의 기본 세 지표다.
2. p95를 어떻게 구하나? → Micrometer 히스토그램 버킷을 `histogram_quantile(0.95, sum by (le) (rate(...[1m])))`로 계산한다. 버킷 경계 사이는 보간값이다.
3. traceId를 어떻게 로그에 넣었나? → tracing 브릿지가 MDC에 넣고, logstash JSON 포맷이 MDC를 필드로 출력한다.
4. 왜 모든 요청을 로그로 남기지 않았나? → 부하 때 초당 천 줄이 된다. 400 이상이거나 100ms 이상인 요청만 남겼다.

### 세미나용 1분 설명

"지표는 Prometheus가 5초마다 긁어 가고, 로그는 JSON으로 파일에 남겨 Loki로 보냅니다. Grafana 한 화면에서 지연이 튀는 시점을 보고, 응답 헤더의 traceId로 그 요청의 로그를 바로 찾습니다. 요청 수, 오류, 지연을 먼저 보고 원인은 로그에서 찾는 순서입니다."

### 회상 질문 5개

<details><summary>1. (개념) 히스토그램 버킷으로 p95를 구하는 식은?</summary>

`histogram_quantile(0.95, sum by (le) (rate(버킷[1m])))`. 버킷 경계 사이는 선형 보간이다.
</details>

<details><summary>2. (왜) 로그 저장소로 Loki를 고른 이유는?</summary>

로그와 지표를 같은 Grafana에서 traceId로 이으려는 목적이고, 구성이 가볍다. ES와의 성능 비교는 하지 않았다.
</details>

<details><summary>3. (트레이드오프) 요청 로그를 느리거나 실패한 것만 남기면 잃는 것은?</summary>

정상 요청의 흔적이다. 정상 요청의 지연 분포는 로그가 아니라 지표(히스토그램)로 본다.
</details>

<details><summary>4. (장애 상황) 앱은 정상인데 Prometheus에 지표가 비면?</summary>

scrape 대상 상태(`/api/v1/targets`)와 `/actuator/prometheus` 응답, 보안 설정의 허용 경로를 순서대로 본다.
</details>

<details><summary>5. (내 프로젝트) traceId는 어디서 만들어지나?</summary>

Micrometer 관측 필터가 요청마다 스팬을 만들고 브릿지가 MDC에 traceId를 넣는다. 응답 헤더는 `TraceIdHeaderFilter`가 붙인다.
</details>

## 2주차: 슬로 쿼리 튜닝 · 알림 장애 주입

### 요구사항

O4, O5. 가상 데이터는 품목 5만 개, 수불 이력 200만 건(한 품목에 30만 건)이다(`obs/sql/01_seed.sql`, 수불 테이블 323MB). 슬로 쿼리 세 개를 조회 API로 만들었다(`ReportController`).

### 찾는 방법

1. 부하를 건 뒤 `pg_stat_statements`를 `total_exec_time` 순으로 본다(`track_io_timing=on`).
2. 상위 문장을 `EXPLAIN (ANALYZE, BUFFERS)`로 본다.
3. 고치고 같은 스크립트(`obs/scripts/measure.py`)로 다시 잰다. 순차 30회의 p50/p95와, 8스레드 20초의 처리량·p95다.

### 케이스 1: 기간 집계 (stock_ledger, 한 달 6만 건 집계)

- 증상: 순차 p50 75.4ms, 8스레드 31.3 req/s, p95 403ms.
- 원인: `pg_stat_statements`에서 이 문장이 총 실행 시간 1위(155초, 665회, 평균 234ms)였다. EXPLAIN은 Parallel Seq Scan으로 200만 행을 읽고 `rows=20731 loops=3`만 남겼다. 공유 버퍼 읽기 6,880,268블록, 적중률 60%.
- 수정: `CREATE INDEX ix_ledger_move_date ON stock_ledger (move_date) INCLUDE (item_id, change_qty)` 후 `VACUUM`. 필요한 컬럼을 INCLUDE해 Index Only Scan(`Heap Fetches: 0`)이 된다. 인덱스 78MB, 생성 약 108ms.
- 결과: 순차 p50 16.9ms, 8스레드 270.2 req/s, p95 41.8ms.

### 케이스 2: OFFSET 페이징 (한 품목 30만 건 중 25만 번째부터 50건)

- 증상: 순차 p50 30.4ms, 8스레드 204 req/s.
- 원인: `item_id, id` 인덱스를 타지만 `OFFSET 250000`은 앞 25만 행을 읽고 버린다. 플랜에서 `Index Scan ... rows=250050`, 실행 45.3ms.
- 수정: keyset 페이징(`WHERE item_id=? AND id > ? ORDER BY id LIMIT 50`). 응답이 OFFSET 방식과 같은 50행인지 확인했다(`keyset == offset rows: True`). 단점은 "N번째 페이지로 점프"가 안 되고 다음/이전만 된다는 것이다.
- 결과: 순차 p50 1.1ms, 8스레드 3,598 req/s, p95 3.1ms. DB 쪽 실행은 0.068ms.

### 케이스 3: 부분 일치 검색 (`name ILIKE '%003217%'`) — 인덱스를 만들었는데 안 빨라진 경우

세 단계로 쟀다(순차 p50 / 8스레드 req/s).

| 단계 | p50 | req/s | 비고 |
|---|---|---|---|
| A. 인덱스 없음 | 19.5ms | 270 | `Index Scan using item_pkey` + 필터(5만 행 훑음) |
| B. pg_trgm GIN 인덱스 생성 | 19.5ms | 259 | 달라진 것이 없다 |
| C. `plan_cache_mode = force_custom_plan` 후 앱 재기동 | 2.4ms | 3,234 | |

- B에서 안 빨라진 이유: 앱이 `ILIKE $1`을 준비된 문장으로 보내고, 같은 문장을 5번 넘게 쓰면 PostgreSQL이 값에 상관없는 범용 계획(generic plan)으로 바꾼다. 같은 문장을 `PREPARE`해서 비교하면 범용 계획은 `item_pkey` 스캔(16.7ms), 값을 보고 만든 개별 계획은 `ix_item_name_trgm` 비트맵 스캔(0.071ms)이다(`plans/c3_prepared_generic_vs_custom.txt`). `psql`로 리터럴을 넣어 EXPLAIN만 해 보면 인덱스를 타서 문제를 놓친다. 앱이 JDBC 드라이버에서 5번째 실행부터 서버 쪽 준비 문장을 쓰는 것이 범용 계획으로 바뀌는 시점이라고 본 것은 추정이다. 전환 횟수는 확인하지 않았다.
- 수정: 역할 단위로 `ALTER ROLE erp SET plan_cache_mode = force_custom_plan`. 대안은 JDBC URL의 `prepareThreshold=0`이다(시도하지 않았다). 실험 뒤에는 역할 설정을 원래대로 되돌렸다.
- 주의: 같은 데이터에서 흔한 패턴(`%볼트 정밀%`, 625행 일치)은 인덱스가 없어도 2.5ms였다. `ORDER BY id LIMIT 50`이 일치 행 50개를 찾는 즉시 멈추기 때문이다. 이 구간에서는 trgm 인덱스가 필요 없다. 앞선 첫 측정에서는 일치 행이 0건인 검색어를 잘못 써서 무효로 처리하고 다시 쟀다.

### 요약 표

| 케이스 | 전 p50 | 후 p50 | 전 req/s (8스레드) | 후 req/s | 수정 |
|---|---|---|---|---|---|
| 1 기간 집계 | 75.4ms | 16.9ms | 31.3 | 270.2 | 커버링 인덱스 |
| 2 OFFSET 25만 | 30.4ms | 1.1ms | 204 | 3,598 | keyset 페이징 |
| 3 ILIKE 희귀 패턴 | 19.5ms | 2.4ms | 270 | 3,234 | trgm 인덱스 + 개별 계획 강제 |

실행 계획 원본은 `results/observability-2/plans/`에 있다.

### 알림 장애 주입

규칙(`obs/prometheus/rules.yml`): 스크레이프 5초, 규칙 평가 5초, 둘 다 `for: 30s`.

| 규칙 | 조건 | 주입 | 결과 |
|---|---|---|---|
| ErpHighErrorRate | 5xx 비율 5% 초과 30초 지속 | 부하 중 DB 컨테이너 중단 70초 | DB 중단 후 55초 뒤 firing(5xx 비율 87.5%), DB 재기동 15초 뒤 resolved |
| ErpHikariPending | 대기 커넥션 5개 초과 30초 지속 | 풀 5개, 인덱스를 지운 느린 집계 쿼리 20스레드 | 부하 시작 후 약 42초 뒤 firing(대기 16), 부하 종료 11초 뒤 resolved |

타임라인 원본은 `alert_db_down.log`, `alert_pool.log`. 알림은 `for: 30s`와 평가·그룹 대기 때문에 장애 후 40~60초 뒤에 울린다. 풀 고갈 시험에서 요청은 모두 200이었고 p95만 737ms였다(풀 대기 타임아웃을 20초로 늘렸기 때문이다). 사용자가 보는 증상은 오류가 아니라 지연이었고, 이 장애는 5xx 알림으로는 못 잡고 대기 커넥션 알림으로 잡혔다. 풀 고갈 시험 로그에는 이전 시험의 해소 알림이 한 번 더 도착했다. 원인은 확인하지 못했다.

### 장애 주입이 드러낸 실제 결함

1. 첫 DB 중단 시험에서 클라이언트가 받은 상태는 500이 아니라 403(100건)이었다(`alert_db_down_run1_403.log`). 예외가 `/error`로 넘어갔는데 보안 설정이 `/error`를 막고 있었다. 서버 지표에는 5xx로 잡혀 알림은 울렸지만 클라이언트에게는 권한 오류로 보였다. 수정: `/error` 허용과 DB 연결 실패 예외를 503으로 돌려주는 핸들러(`ApiExceptionHandler`, 요청 스레드에서 로그를 남겨 traceId가 붙는다). 다시 시험하니 503 96건, 500 4건이었다.
2. 이 로그 줄들에는 traceId가 없었다(Tomcat이 요청 스레드 밖에서 남긴 줄). 핸들러에서 로그를 남기게 해서 traceId가 붙었고, 응답 헤더의 traceId로 Loki를 검색하면 `SQLState 57P01`(관리자 명령으로 연결 종료)이 같은 요청 줄에서 나온다(`loki_trace_lookup.txt`).

기존 테스트 중 인증·감사·회계·정합성·롤백 24개를 다시 돌려 모두 통과했다(실패 0). 전체 테스트(Kafka 포함)는 이 브랜치에서 돌리지 않았다.

### 대안 비교

| 문제 | 고른 것 | 대안과 한계 |
|---|---|---|
| 기간 집계 | 커버링 인덱스 | 월별 집계 테이블(머티리얼라이즈드 뷰)이 더 빠르지만 갱신 비용과 지연이 생긴다. 시도하지 않았다. |
| 깊은 페이징 | keyset | OFFSET 유지 시 뒤 페이지로 갈수록 느려진다. 임의 페이지 점프를 포기해야 한다. |
| 범용 계획 | 역할 설정으로 개별 계획 강제 | `prepareThreshold=0`은 서버 쪽 준비 문장을 끈다. 둘 다 계획 수립 비용을 매번 낸다. 이 쿼리에서 계획 수립은 0.26~0.86ms(EXPLAIN의 Planning Time)였다. |

### 막힌 점과 해결

- 케이스 3의 첫 측정이 0건짜리 검색어라 무효였다. 일치 행 수를 먼저 확인하고 다시 쟀다.
- 인덱스를 만든 뒤에도 API가 그대로였다. `psql` 리터럴 EXPLAIN은 인덱스를 타서 속았다. `PREPARE`로 범용 계획을 강제해 원인을 확인했다.
- 장애 주입에서 403이 나와 보안 설정 결함을 찾았다.

### 얻은 점

- 인덱스를 만드는 것과 쿼리가 그 인덱스를 타는 것은 다르다. 앱이 실제로 보내는 형태(준비된 문장)로 확인해야 한다.
- 장애 주입은 알림만이 아니라 "장애 때 사용자에게 무엇이 보이는가"를 점검한다.

### 면접 꼬리질문

1. 슬로 쿼리를 어떻게 찾았나? → `pg_stat_statements`의 총 실행 시간 순으로 상위 문장을 보고 EXPLAIN (ANALYZE, BUFFERS)로 읽은 블록 수와 스캔 방식을 봤다.
2. 인덱스를 만들었는데 안 빨라지면? → 실제 앱의 쿼리 형태로 계획을 본다. 이번에는 범용 계획이 trgm 인덱스를 못 썼다.
3. OFFSET 페이징의 문제는? → 앞 행을 읽고 버린다. 25만 번째에서 45ms, keyset은 0.07ms였다.
4. 알림이 장애 후 1분 가까이 뒤에 울린 이유는? → `for: 30s`, 규칙 평가 주기, 그룹 대기, 5xx 비율이 문턱을 넘는 시간의 합이다. 줄이면 오탐이 늘어난다.
5. 풀 고갈은 왜 5xx 알림으로 안 잡혔나? → 대기 타임아웃을 20초로 늘려 요청이 느려지기만 하고 실패하지 않았다. 대기 커넥션 지표 알림이 필요했다.

### 세미나용 1분 설명

"느린 쿼리는 감으로 찾지 않고 pg_stat_statements로 총 시간 1위를 찾습니다. 그 쿼리를 EXPLAIN으로 보면 200만 행을 전부 읽고 있었고, 커버링 인덱스를 만들었더니 75ms가 17ms로 줄었습니다. 그런데 부분 일치 검색은 인덱스를 만들어도 그대로였습니다. 앱이 준비된 문장을 쓰다 보니 값을 모르는 범용 계획으로 바뀌어 인덱스를 못 탔던 겁니다. 개별 계획을 강제했더니 19.5ms가 2.4ms가 됐습니다. 장애도 직접 일으켜서, 알림이 55초 뒤 울리고 복구 15초 뒤 해소되는 걸 확인했습니다."

### 회상 질문 5개

<details><summary>1. (개념) 범용 계획과 개별 계획의 차이는?</summary>

개별 계획은 실제 값을 보고 만든다. 범용 계획은 값을 모른 채 만들어 재사용한다. 값에 따라 최적이 달라지는 쿼리에서 범용 계획이 나쁜 선택을 할 수 있다.
</details>

<details><summary>2. (왜) OFFSET 25만이 느린 이유는?</summary>

앞의 25만 행을 읽은 뒤 버리고 50행을 돌려준다. 읽는 행 수가 페이지 번호에 비례한다.
</details>

<details><summary>3. (트레이드오프) 커버링 인덱스(INCLUDE)의 비용은?</summary>

인덱스 크기가 커지고(78MB) 쓰기가 느려진다. Index Only Scan은 가시성 맵이 최신이어야 힙 접근을 피한다(VACUUM).
</details>

<details><summary>4. (장애 상황) DB가 죽었을 때 클라이언트가 403을 받았다면?</summary>

예외가 /error로 넘어갔는데 보안 설정이 /error를 막아 버린 것이다. /error 허용과 예외를 503으로 매핑해서 고쳤다.
</details>

<details><summary>5. (내 프로젝트) 풀 고갈 알림은 어떤 지표로 하나?</summary>

`hikaricp_connections_pending > 5`가 30초 이어지면. 이 경우 요청은 성공하고 느려지기만 해서 5xx 알림으로는 못 잡는다.
</details>

## 3주차: 정리와 한계

- 로그 수집을 Loki로 했고 Elasticsearch로 비교하지 않았다. NoSQL 항목은 이 작업에 포함하지 않았다(로그 저장소가 NoSQL 계열이긴 하지만 설계·튜닝을 한 것은 아니다).
- 슬로 쿼리 세 개는 내가 만든 가상 데이터와 조회 API에서 재현한 것이다. 실제 운영 쿼리가 아니다.
- 부하 생성기가 파이썬 스레드라 처리량 절대값은 낮을 수 있다. 전후 비교는 같은 도구로 했다.
- 알림 시험은 로컬 단일 인스턴스, 단일 시나리오 1회씩이다. 반복 변동은 재지 않았다.
- 범용 계획 전환 시점(JDBC 5회 실행 후)은 추정이며 확인하지 않았다.
- 풀 고갈 시험의 중복 해소 알림 원인은 확인하지 못했다.

## 재현

```bash
docker compose -f obs/docker-compose.yml up -d
export JAVA_HOME=$(/usr/libexec/java_home -v 21); mvn -DskipTests package
obs/scripts/start-app.sh &
docker exec -i erp-obs-db psql -U erp -d erp < obs/sql/01_seed.sql
python3 obs/scripts/measure.py before            # 튜닝 전
docker exec -i erp-obs-db psql -U erp -d erp < obs/sql/02_fix.sql
python3 obs/scripts/measure.py after             # 튜닝 후
python3 obs/webhook/sink.py logs/alerts.log &    # 알림 수신기
obs/scripts/inject_db_down.sh; obs/scripts/inject_pool.sh
```

대시보드: http://localhost:13000 (로컬 전용, 익명 접근 허용 설정).
