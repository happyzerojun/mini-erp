<div align="center">
  <img width="160" height="160" alt="미니 ERP 계산기 캐릭터" src="images/logo.png" />
  <h1>미니 ERP: 재고 동시성·복식부기 전표·월 마감·감사 로그</h1>
  <p><a href="https://github.com/happyzerojun/mini-erp/actions/workflows/ci.yml"><img src="https://github.com/happyzerojun/mini-erp/actions/workflows/ci.yml/badge.svg?branch=main" alt="CI"></a></p>
  <p><strong>동시에 들어온 출고 요청에도 재고가 음수가 되지 않고, 마감한 달의 숫자는 바뀌지 않는 ERP 핵심 업무 백엔드</strong></p>
  <p>🧪 <b>테스트</b> 14개 (H2 · PostgreSQL 16 · Oracle Free 23 모두 통과) &nbsp;·&nbsp; ⚠️ 모든 품목·거래처·금액은 <b>가상 데이터</b></p>
</div>

> **가상 데이터로 만든 개인 학습 프로젝트입니다.** 품목·거래처·금액은 모두 테스트용 가상 값이고, 실제 회사 데이터나 상용 ERP(더존 등)의 소스·화면·모듈을 사용하거나 재현하지 않았습니다. 상용 ERP를 써 본 경험이 아니라, ERP의 핵심 업무(재고 정합성, 전표 정합성, 마감 통제)를 직접 설계하고 구현해 본 기록입니다. 아래 수치는 한 대의 개발 머신(H2 인메모리, 같은 머신의 로컬 PostgreSQL 16)에서 잰 값이라 운영 환경 성능을 뜻하지 않습니다.

## 문제 · 해결 · 결과

- **문제**: 두 요청이 동시에 재고를 읽고 각자 차감하면 재고가 음수가 되거나 초과 출고가 나간다. 입출고와 전표가 따로 저장되면 한쪽만 남고, 마감한 달의 숫자가 사후에 바뀌면 결산이 어긋난다.
- **해결**: 재고 차감을 조건부 UPDATE, `@Version` 낙관적 락, `SELECT ... FOR UPDATE` 세 방식으로 구현해 같은 시나리오로 비교했다. 입출고 한 건은 기간 검사, 재고 변경, 수불 이력, 복식부기 전표, 감사 로그를 한 트랜잭션으로 묶어 어느 단계가 실패해도 전부 롤백한다. 전표와 수불·감사 로그는 INSERT 전용이고, 마감한 달은 입고·출고·전표·역분개가 모두 423으로 막히며 정정은 열린 달의 역분개 전표로만 한다.
- **결과**: H2와 PostgreSQL 16 양쪽에서 테스트 14개 통과. 재고 10개에 요청 100건(스레드 32)을 동시에 보내면 세 방식 모두 정확히 10건만 성공하고 최종 재고가 0이다. 락 없이 읽고 덮어쓰는 비교용 방식은 PostgreSQL에서 100건이 전부 성공(90개 초과 출고), H2에서는 70건 성공(60개 초과)했다. 이 방식의 값은 실행마다 달라진다(아래 "락 없음 결과의 변동" 참고). Swagger UI, Docker Compose 구성, 장애 점검·롤백 runbook, 정합성 점검 API를 갖췄다.

## 💻 Tech Stack

| 구분 | 기술 |
|---|---|
| **Backend** | ![Java 21](https://img.shields.io/badge/Java_21-007396?style=flat&logo=openjdk&logoColor=white) ![Spring Boot 3.4](https://img.shields.io/badge/Spring_Boot_3.4-6DB33F?style=flat&logo=springboot&logoColor=white) ![Spring Data JPA](https://img.shields.io/badge/Spring_Data_JPA-6DB33F?style=flat&logo=spring&logoColor=white) ![Maven](https://img.shields.io/badge/Maven-C71A36?style=flat&logo=apachemaven&logoColor=white) ![springdoc](https://img.shields.io/badge/Swagger_UI-85EA2D?style=flat&logo=swagger&logoColor=black) |
| **Database** | ![H2](https://img.shields.io/badge/H2-09476B?style=flat&logo=h2database&logoColor=white) ![PostgreSQL 16](https://img.shields.io/badge/PostgreSQL_16-4169E1?style=flat&logo=postgresql&logoColor=white) ![Oracle Free 23](https://img.shields.io/badge/Oracle_Free_23-F80000?style=flat&logo=oracle&logoColor=white) |
| **Test / Infra** | ![JUnit5](https://img.shields.io/badge/JUnit5-25A162?style=flat&logo=junit5&logoColor=white) ![Docker Compose](https://img.shields.io/badge/Docker_Compose-2496ED?style=flat&logo=docker&logoColor=white) ![GitHub Actions](https://img.shields.io/badge/GitHub_Actions-2088FF?style=flat&logo=githubactions&logoColor=white) |

## ✨ 화면

**▶ 내레이션 시연 영상 (61초, 목소리·배경음 포함)**

https://github.com/user-attachments/assets/40e30d86-f9a6-4282-b08e-066babccec97

<sub>재생이 안 되면 [영상 파일](docs/demo/narrated.mp4)을 열어 주세요.</sub>

**GIF**

`mvn spring-boot:run`(H2)으로 띄운 앱에 curl을 보낸 실제 실행 결과예요. 재고 10개에 1개짜리 출고 100건을 32개씩 동시에 보내도 정확히 10건만 성공하고, 마감한 달의 출고는 423으로 막혀요. 명령 목록은 [docs/demo/scenario.json](docs/demo/scenario.json), 영상은 [docs/demo/demo.mp4](docs/demo/demo.mp4)예요.

<img src="docs/demo/demo.gif" width="760" alt="재고 동시성·마감 시연"/>

## 구조

```
POST /api/stock/receipts | shipments        InventoryService (낙관적 락 재시도는 트랜잭션 밖)
        │                                          │
        │                                   InventoryTx  @Transactional 한 건 = 한 트랜잭션
        │                                    1 PeriodService.requireOpen(date)   마감이면 423
        │                                    2 재고 변경 (CONDITIONAL | OPTIMISTIC | PESSIMISTIC)
        │                                    3 stock_ledger INSERT (수불, 수정·삭제 불가)
        │                                    4 JournalService.post  차변합=대변합 검증 + DB CHECK
        │                                    5 AuditService.record  누가·언제·전/후 값
        ▼
 stock / stock_ledger / journal_entry / journal_line / accounting_period / audit_log (H2 또는 PostgreSQL)
```

| 업무 | 전표(원 단위, 표준원가 방식) |
|---|---|
| 입고 | 차변 재고자산(1100) / 대변 매입채무(2100) |
| 출고 | 차변 매출채권(1200) / 대변 매출(4100), 차변 매출원가(5100) / 대변 재고자산(1100) |
| 정정 | 원전표의 차대를 뒤집은 역분개 전표를 열려 있는 달에 올림(원전표는 그대로) |

HTTP 상태: 재고 부족 409, 마감 기간 423, 차대 불일치 422, 대상 없음 404, 입력 오류 400. 호출자는 `X-Actor` 헤더로 넘기고 감사 로그에 남는다(인증은 구현하지 않았다).

## API 문서 (Swagger UI)

실행 후 `http://localhost:18480/swagger-ui/index.html`. 입출고·전표 역분개·월 마감·시산표·정합성 점검·감사 로그 API가 보인다.

![Swagger UI 전체](docs/img/swagger-overview.png)

재고(10개)보다 많은 50개를 출고하면 409와 사유가 돌아온다. 같은 화면에서 직접 실행한 결과다.

![출고 409 응답](docs/img/swagger-shipment-409.png)

## 실행법

```bash
mvn test                                  # H2, 테스트 14개(약 2분). 비교표는 target/ 아래에 생성
mvn spring-boot:run                       # http://localhost:18480 , H2 인메모리

# PostgreSQL 16 로컬 DB에 대해 실행
export DB_URL=jdbc:postgresql://localhost:5432/erp DB_USER=erp DB_PASSWORD=erp
mvn test -Dspring.profiles.active=postgres -Dspring.jpa.hibernate.ddl-auto=create   # 주의: 테이블을 지우고 다시 만든다
mvn spring-boot:run -Dspring-boot.run.profiles=postgres

# Oracle (컨테이너를 따로 띄운다)
docker run -d --name oracle-erp -p 1521:1521 -e ORACLE_PASSWORD=erpadmin -e APP_USER=erp -e APP_USER_PASSWORD=erp gvenzl/oracle-free:23-slim-faststart
mvn test -Dspring.profiles.active=oracle -Dspring.jpa.hibernate.ddl-auto=create   # 약 15분, 테이블을 지우고 다시 만든다

# Docker Compose (앱 + PostgreSQL, 헬스체크 포함)
docker compose up -d --build
```

JDK 21, Maven 3.9, PostgreSQL 16.15에서 테스트를 돌렸다. `docker-compose.yml`과 `Dockerfile`은 `docker compose config`로 문법만 확인했고 컨테이너를 띄워 보지는 못했다(개발 환경에 Docker 데몬이 없었다). 같은 설정(postgres 프로파일, readiness 헬스체크)은 jar를 PostgreSQL에 직접 붙여 기동해 확인했다. 점검·롤백 절차는 [docs/RUNBOOK.md](docs/RUNBOOK.md).

## 재고 차감 동시성 비교

시나리오마다 새 품목 하나(핫 로우 하나)를 모든 스레드가 건드린다. 각 시나리오 앞에서 워밍업을 한 번 돌렸고, 아래는 같은 코드·같은 머신에서 H2와 PostgreSQL을 연달아 한 번씩 잰 값이다. 원본 표는 `results/concurrency-report-h2.md`, `results/concurrency-report-postgres.md`이고 아래 수치는 이 파일과 같다.

**A. 품절 경합** (재고 10, 요청 100, 스레드 32)

| 방식 | DB | 성공 | 재고부족 | 기타실패 | 최종재고 | 기대재고 | 정합 | 낙관적 재시도 | 소요(ms) |
|---|---|---|---|---|---|---|---|---|---|
| 조건부 UPDATE | H2 | 10 | 90 | 0 | 0 | 0 | O | 0 | 44 |
| 조건부 UPDATE | PostgreSQL | 10 | 90 | 0 | 0 | 0 | O | 0 | 94 |
| 낙관적 락 | H2 | 10 | 90 | 0 | 0 | 0 | O | 19 | 31 |
| 낙관적 락 | PostgreSQL | 10 | 90 | 0 | 0 | 0 | O | 117 | 102 |
| 비관적 락 | H2 | 10 | 90 | 0 | 0 | 0 | O | 0 | 23 |
| 비관적 락 | PostgreSQL | 10 | 90 | 0 | 0 | 0 | O | 0 | 75 |
| 락 없음(NAIVE) | H2 | 70 | 30 | 0 | 7 | -60 | X | 0 | 62 |
| 락 없음(NAIVE) | PostgreSQL | 100 | 0 | 0 | 7 | -90 | X | 0 | 391 |

**B. 처리량** (재고 2000, 요청 2000, 스레드 16)

| 방식 | DB | 성공 | 기타실패(재시도 포기) | 최종재고 | 기대재고 | 정합 | 낙관적 재시도 | 소요(ms) |
|---|---|---|---|---|---|---|---|---|
| 조건부 UPDATE | H2 | 2000 | 0 | 0 | 0 | O | 0 | 1896 |
| 조건부 UPDATE | PostgreSQL | 2000 | 0 | 0 | 0 | O | 0 | 6361 |
| 낙관적 락 | H2 | 1999 | 1 | 1 | 1 | O | 4263 | 2045 |
| 낙관적 락 | PostgreSQL | 1900 | 100 | 100 | 100 | O | 13713 | 8796 |
| 비관적 락 | H2 | 2000 | 0 | 0 | 0 | O | 0 | 1459 |
| 비관적 락 | PostgreSQL | 2000 | 0 | 0 | 0 | O | 0 | 5964 |
| 락 없음(NAIVE) | H2 | 2000 | 0 | 1888 | 0 | X | 0 | 1564 |
| 락 없음(NAIVE) | PostgreSQL | 2000 | 0 | 1876 | 0 | X | 0 | 6099 |

읽는 법
- 기대재고는 초기재고에서 성공 건수를 뺀 값이다. 최종재고와 다르면 정합 X.
- NAIVE는 읽고 검사한 뒤 절대값으로 덮어쓰는 비교용 방식이다. A에서 재고 10개를 PostgreSQL은 100건 전부(90개 초과), H2는 70건(60개 초과) 출고했다. B에서는 2000건이 모두 성공했는데 재고가 1,876~1,888개 남아 갱신 손실이 112~124건 생겼다.
- 낙관적 락은 정합은 지키지만 B에서 재시도가 폭증한다. 재시도 30회를 다 쓰고 포기한 요청이 PostgreSQL에서는 100건(5%), H2에서는 1건이었다. 포기한 요청은 재고가 있는데도 실패한 것이라, 재고 한 행에 쓰기가 몰리는 곳에는 맞지 않는다. 이 포기 건수도 실행마다 달라진다(PostgreSQL 100~131건, H2 0~3건을 봤다).
- PostgreSQL이 H2보다 B에서 3~4배 느린 것은 디스크 커밋(WAL 동기화) 때문으로 추정한다. 확인하지 않았다.

### 락 없음 결과의 변동

NAIVE는 스레드 실행 순서에 따라 결과가 달라지는 비결정적 실험이다. 같은 코드·같은 머신에서 반복해 본 범위는 다음과 같고, 이 범위 밖의 값을 보장하지 않는다.

| 항목 | 관찰 범위 | 이 README 표의 값 |
|---|---|---|
| A에서 성공 건수(H2, 6회) | 70~90건 | 70건 |
| A에서 성공 건수(PostgreSQL, 3회) | 100건(3회 모두) | 100건 |
| B 최종재고(기대 0, H2, 6회) | 1,839~1,888 | 1,888 |
| B 최종재고(기대 0, PostgreSQL, 3회) | 1,876~1,880 | 1,876 |

그래서 "몇 건 초과 출고"라는 수치는 한 번의 측정값이다. 변하지 않는 사실은 "락 없이 읽고 덮어쓰면 항상 재고 10개보다 많이 출고했고(재고 정합 X), 세 방식은 매번 정합 O였다"는 것이다. 테스트는 NAIVE 결과를 단정하지 않고 표에만 기록한다.

| 방식 | 장점 | 약점 |
|---|---|---|
| 조건부 UPDATE | 읽기·검사·쓰기가 한 문장이라 가장 단순하고 락 보유 시간이 짧다 | 수량 외에 검사할 규칙이 늘면 SQL에 다 넣어야 한다 |
| 낙관적 락(`@Version`) | 락을 안 잡아 읽기 비용이 없고 충돌이 드문 곳에 적합 | 같은 행에 경합이 몰리면 재시도가 폭증한다. 재시도는 트랜잭션 밖에서 해야 한다 |
| 비관적 락 | 경합이 심해도 결과가 예측 가능 | 락을 잡은 채 대기하므로 처리량이 락 보유 시간에 묶이고, 여러 품목을 잡을 때 순서를 고정하지 않으면 데드락 위험 |

### 비관적 락이 더 빨랐던 이유를 확인한 실험

처음 H2에서 B 시나리오를 잴 때 조건부 UPDATE(3.2~5.1초)가 비관적 락(1.5초)보다 2~3배 느렸다. 락 방식 자체의 차이인지 확인하려고 두 가지를 했다.

1. **JPA 없이 JDBC만으로 같은 핫 로우를 차감**(`RawLockExperimentTest`, 요청 2000, 스레드 16, 3회 측정). 조건부 UPDATE가 같거나 더 빨랐다. 락 방식 자체는 원인이 아니다.

| 변형 | DB | 조건부 UPDATE (ms) | SELECT FOR UPDATE 후 UPDATE (ms) |
|---|---|---|---|
| 차감만 | H2 | 32, 29, 27 | 64, 70, 59 |
| 차감 + INSERT 3건 | H2 | 88, 63, 38 | 113, 110, 69 |
| 차감만 | PostgreSQL | 1051, 1364, 974 | 1227, 1287, 1375 |
| 차감 + INSERT 3건 | PostgreSQL | 1992, 1737, 1659 | 1714, 1729, 1862 |

2. **앱 경로 변형**: 조건부 UPDATE 쿼리에서 `flushAutomatically`·`clearAutomatically`를 빼고, 이어서 `versioned`도 뺐지만 시간이 줄지 않았다(약 1.8~2.4초로 같은 범위). 대신 워밍업을 300건에서 1,000건으로 늘리자 H2의 격차가 2~3배에서 1.2~1.3배(1.9초 대 1.5초)로 줄었다.

결론: 초기의 2~3배 차이는 대부분 측정 순서와 워밍업 부족이었다. 워밍업 후에도 H2에서 조건부 UPDATE가 20~30% 느린 채로 남았는데 원인은 확인하지 못했다. PostgreSQL에서는 조건부 UPDATE와 비관적 락이 비슷했다(6.4초 대 6.0초, 순서가 바뀌는 실행도 있었다). 한 번에 한 가지 변수만 바꿔 본 실험이 아니고 실행 횟수가 적어 "락 방식에 따른 차이는 없다"까지 말할 수는 없다.

## 테스트가 확인하는 것

| 테스트 | 내용 |
|---|---|
| ConcurrencyComparisonTest | 네 방식 비교, 정합성(최종재고=기대재고, 수불 합=재고, 전표 수=성공 수+1). NAIVE는 기록만 하고 단정하지 않음 |
| RollbackTest | 재고를 줄인 뒤 전표 단계에서 실패하면 재고·수불·감사 로그가 모두 원복. 재고 부족이면 아무것도 남지 않음 |
| AccountingTest | 입출고 전표 금액과 시산표 차대 일치, 차대 불일치·한쪽 라인·양쪽 금액 거부, 서비스를 우회한 SQL도 CHECK로 거부, 마감 후 4종 쓰기 차단과 역분개, 전표 수정·삭제 차단 |
| AuditAndApiTest | 감사 로그의 행위자·전후 값, 감사 로그 삭제 차단, 409·423·400 응답과 `X-Actor` |
| IntegrityTest | 현재고≠수불합, 차대 불일치 전표를 점검 API가 잡아냄 |
| IndexImpactTest | 수불 20만 건 인덱스 유무 비교 |
| RawLockExperimentTest | JDBC 직접 조건부 UPDATE 대 SELECT FOR UPDATE 비교(위 실험) |

## 인덱스 영향과 트래픽 증가 시 병목

수불 이력 20만 건(품목 2,000개, 품목당 약 100행)에서 `item_id` 조회 300회와 적재 시간. 1회 실행이고 둘 다 PK 인덱스는 있다. 원본은 `results/index-report-*.md`.

| 항목 | DB | 인덱스 있음 (item_id, id) | 인덱스 없음 |
|---|---|---|---|
| 20만 건 적재(5,000건 배치) | H2 | 1,035 ms | 482 ms |
| item_id 조회 300회 | H2 | 16 ms | 4,587 ms |
| 20만 건 적재(5,000건 배치) | PostgreSQL | 3,341 ms | 2,467 ms |
| item_id 조회 300회 | PostgreSQL | 58 ms | 2,777 ms |

- 조회는 48배(PostgreSQL)~290배(H2) 빨라지고 적재는 1.4~2.1배 느려졌다. 수불·전표처럼 조회가 많은 테이블은 인덱스가 이득이지만, 쓰기만 많은 로그에 인덱스를 더하면 쓰기 비용이 늘어난다. 이 프로젝트의 인덱스는 `stock_ledger(item_id, id)`, `journal_entry(period_ym, entry_date)`, `journal_line(account_id, entry_id)`, `audit_log(entity_type, entity_id)`다.
- 병목 1: 인기 품목 한 행에 출고가 몰리면 위 B 시나리오처럼 그 행의 락이 처리량의 상한이 된다. 서버를 늘려도 DB 한 행은 그대로라서 늘어나지 않는다. 대응은 재고 행 분할(창고·로트 단위)이나 큐로 직렬화인데 구현하지 않았다.
- 병목 2: 전표 라인 테이블은 거래마다 2~4행씩 쌓여 가장 빨리 커진다. 월 단위 파티셔닝과 집계 테이블이 필요해질 수 있다. 측정하지 않았다.
- 병목 3: 감사 로그를 같은 트랜잭션에 쓰므로 업무 쓰기마다 INSERT가 하나씩 늘어난다. 로그를 비동기로 빼면 부하는 줄지만 업무가 롤백돼도 로그가 남거나 반대로 유실되는 문제가 생긴다.

## Oracle 실측

같은 코드를 Oracle Database Free 23.26(gvenzl/oracle-free:23-slim-faststart, Windows의 Docker Desktop·WSL2 컨테이너)에 붙여 `mvn test -Dspring.profiles.active=oracle`로 돌렸다. 테스트 14개가 전부 통과했다. 원본 표는 `results/*-oracle.md`.

Oracle에서만 고친 것은 하나다. 테스트가 JDBC로 직접 만드는 테이블에 쓴 `bigint`는 Oracle에 없는 타입이라 `numeric(19)`로, `now()`는 `current_timestamp`로 바꿨다(H2에서 14개 재통과 확인). 엔티티·서비스 코드는 고치지 않았다. Hibernate가 `IDENTITY`를 Oracle의 `GENERATED BY DEFAULT ON NULL AS IDENTITY`로 만들어 준다.

**A. 품절 경합**(재고 10, 요청 100, 스레드 32): 조건부 UPDATE, 낙관적 락, 비관적 락 모두 정확히 10건 성공, 최종재고 0. 락 없음은 100건이 전부 성공해 90개를 초과 출고했다. PostgreSQL 결과와 같다.

**B. 처리량**(재고 2000, 요청 2000, 스레드 16): 조건부 UPDATE와 비관적 락은 2000건 성공. 낙관적 락은 재시도 30회를 다 쓰고 포기한 요청이 약 650건(32%)이었다. PostgreSQL 100건(5%)보다 훨씬 많다. 락 없음은 최종재고가 약 1,875개 남아 갱신 손실이 났다.

B의 소요 시간은 방식과 무관하게 약 80~87초였다. 같은 시나리오가 로컬 PostgreSQL에서 약 6초였지만, Oracle은 Docker 컨테이너 안에서 돌렸으므로 DB 간 속도 비교로 읽으면 안 된다. 원인은 대기 이벤트로 확인했다. 실행 중 3초마다 `v$session`을 찍은 162개 표본에서 활성 세션 대부분(약 15개 중 14~15개)이 `enq: TX - row lock contention`을 기다렸고, 락을 쥔 한 세션은 주로 클라이언트 응답(`SQL*Net message from client`)을 기다렸다. 재고 한 행에 쓰기가 몰려 락 보유 시간이 곧 처리량이 된 것이다. 보유 시간 중 컨테이너 왕복 지연이 얼마인지는 쪼개 보지 않았다.

**락 옵션**(`db/oracle/03_experiments.sql`, 세션 A가 12초간 행을 쥔 상태):

| 방식 | 결과 |
|---|---|
| FOR UPDATE | A가 커밋할 때까지 대기(실측 5.39초 후 통과) |
| FOR UPDATE NOWAIT | 0.00초에 ORA-00054로 실패 |
| FOR UPDATE WAIT 3 | 3.01초 후 ORA-00054로 실패 |
| FOR UPDATE SKIP LOCKED | 0.00초에 0건 반환 |

**INSERT 전용 트리거**(`02_triggers.sql`): 전표·전표 라인·수불·감사 로그에 SQL로 UPDATE나 DELETE를 하면 ORA-20001로 막힌다. JPA를 거치지 않는 경로도 막는다는 뜻이다.

**마감 경합**(`02_triggers.sql`의 기간 검사 트리거): 세션 A가 2099-01을 CLOSED로 바꾸고 커밋하기 전에 세션 B가 같은 달 전표를 넣으면 트리거를 통과해 마감된 달에 전표가 들어갔다. 트리거가 커밋되지 않은 변경을 보지 못하기 때문이다. 커밋 후에는 ORA-20423으로 막힌다. `04_trigger_period_lock.sql`은 기간 행을 `FOR UPDATE`로 읽어 이 구멍을 막는다. 같은 실험에서 B는 A의 커밋까지 6.14초 기다린 뒤 ORA-20423으로 거부됐다. 대신 같은 달 전표 입력이 기간 행 하나에서 직렬화된다. 비용은 8세션이 전표를 2,000건씩(건마다 커밋, 합계 16,000건) 넣는 시간으로 쟀다. 트리거 없음 4.2초·7.6초, 조회만 하는 v1 5.5초, FOR UPDATE v2 12.9초·15.0초(두 번씩 잰 값, 같은 컨테이너). v2가 대략 2~3배 걸렸고 값이 실행마다 흔들리므로 방향만 믿을 것.

**ID 생성 방식**(8세션이 2,000건씩, 건마다 커밋, 합계 16,000건, 두 번씩 측정, 같은 컨테이너): IDENTITY 4.5초·5.1초, SEQUENCE CACHE 20 4.8초·4.7초, SEQUENCE NOCACHE 15.0초·10.9초. 이 프로젝트가 쓰는 IDENTITY는 SEQUENCE를 기본 캐시로 쓰는 것과 차이가 없었고, 캐시를 끄면 2~3배 느렸다. 실제 앱(JPA) 경로가 아니라 SQL 직접 입력이라 방향만 참고할 것.

**인덱스**: `stock_ledger`의 `(item_id, id)` 인덱스가 있을 때 실행계획은 `INDEX RANGE SCAN DESCENDING`, 없을 때는 `TABLE ACCESS FULL` 뒤 `SORT ORDER BY STOPKEY`였다. 20만 건에서 item_id 조회 300회는 661ms 대 2,365ms(인덱스 있음 대 없음)였고, 적재는 7,572ms 대 6,969ms로 거의 차이가 없었다.

위 PostgreSQL·H2 수치는 앞 절에서 잰 값을 그대로 가져온 것이다. Oracle은 컨테이너에서 돌렸으므로 절대 시간은 비교하지 않고, 정합성(성공 건수, 최종재고)과 락 동작만 비교했다.

## 한계

- 인증·권한, 입력자와 승인자 분리는 구현하지 않았다. 행위자는 `X-Actor` 헤더 문자열이다.
- 원가는 품목별 표준원가 하나다. 이동평균·선입선출, 부가세, 구매·판매 주문 단계는 없다.
- 기간 행이 없는 달을 마감하는 순간 이미 진행 중인 입출고가 마감 직후에 커밋될 수 있다. 기간 행을 미리 만들고 입출고가 공유 락을 잡으면 막을 수 있는데 하지 않았다(`PeriodService` 주석).
- 감사 로그·전표의 INSERT 전용은 앱에서는 JPA 계층에서 막는다. Oracle용 트리거는 `db/oracle/`에 스크립트로만 두었고 앱이 자동 적용하지 않는다. PostgreSQL용 트리거는 만들지 않았다.
- 스키마 마이그레이션 도구(Flyway)가 없고 Compose 기본값은 `ddl-auto=update`다.
- 동시성 수치는 단일 머신, 시나리오당 1회 측정이고 PostgreSQL도 같은 머신의 로컬 인스턴스다. 네트워크가 있는 운영 구성에서는 달라진다. Docker Compose 파일(앱+PostgreSQL)은 기동해 보지 못했다. Oracle은 `docker run`으로 따로 띄워 실행했다.

## 고지

학습용 가상 프로젝트. 코드 상당 부분은 AI 코딩 도구와 함께 작성했고, 설계 판단과 테스트 시나리오 선택·검증은 작성자가 했다.
