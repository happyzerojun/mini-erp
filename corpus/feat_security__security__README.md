# 보안과 인증 점검 (feat/security)

범위는 루트의 mini-erp 앱 하나다. `msa/`, `ha/` 하위 모듈은 건드리지 않았다.

## 한 줄 결과

| 항목 | 수정 전 | 수정 후 |
|---|---|---|
| 인증 | 없음. `X-Actor` 헤더를 그대로 믿음 | JWT 액세스(15분) + 일회용 리프레시 토큰, 역할 2개(ADMIN, CLERK) |
| 의존성 취약점(Trivy, 고유 CVE) | 112건, 22개 패키지 (CRITICAL 10, HIGH 43, MEDIUM 44, LOW 15) | 2건, 1개 패키지 (CRITICAL 2, 아래 사유로 예외) |
| SAST(Semgrep 128규칙) | 4건 (k8s 매니페스트) | 0건 (3건 수정, 1건은 사유를 달아 억제) |
| 시크릿(Gitleaks, 커밋 42개) | 0건 | 0건 |
| 테스트 | 22개 | 35개 (인증 13개 추가, 1개 건너뜀은 기존 Kafka 실험) |

스캔 원본: `scan-before/`, `scan-after/` (JSON). 같은 도구, 같은 규칙으로 두 번 돌렸다.

## 1. 리프레시 토큰 회전과 재사용 탐지

흐름
1. `POST /auth/login` → 액세스 토큰(JWT HS256, 15분)과 리프레시 토큰(무작위 32바이트).
2. `POST /auth/refresh` → 쓴 리프레시 토큰은 `ROTATED`가 되고 새 토큰이 나온다. 같은 로그인에서 나온 토큰은 `familyId`로 묶인다.
3. 이미 `ROTATED`인 토큰이 다시 오면 탈취로 보고 그 `familyId`의 토큰을 전부 `REVOKED`로 바꾼다. 응답은 401.
4. `POST /auth/logout` → 그 가족 전체 폐기.

설계 판단
- 토큰 원문은 DB에 두지 않고 SHA-256 해시만 둔다(테스트로 확인). 리프레시 토큰은 무작위 256비트라 느린 해시가 필요 없다.
- 회전은 `update ... set status='ROTATED' where id=? and status='ACTIVE'`의 영향 행 수로 판정한다. 같은 토큰으로 동시에 요청이 오면 한 요청만 1을 받는다. 락을 따로 걸지 않는다.
- 폐기는 요청이 401로 끝나도 커밋되어야 하므로 예외를 던지기 전에 트랜잭션을 끝내는 구조로 썼다(`TransactionTemplate`로 결과만 돌려받고 밖에서 던진다).
- 만료된 토큰은 거절하지만 가족을 폐기하지 않는다. 시간이 지나 못 쓰는 것과 도난은 다르다.
- 로그인은 없는 계정에도 같은 BCrypt 비교를 해서 응답 시간으로 계정 존재를 알기 어렵게 했다. 오류 문구는 둘 다 같다.
- 감사 로그의 "누가"는 검증된 토큰의 `sub`로 채운다. `X-Actor` 헤더는 무시한다.
- 권한: 조회와 입출고는 ADMIN·CLERK, 월 마감·역분개·감사 로그 조회는 ADMIN만.
- 키와 관리자 비밀번호는 코드에 없다. `ERP_JWT_SECRET`(32바이트 이상), `ERP_ADMIN_PASSWORD` 환경변수로만 받는다. 비밀번호가 없으면 admin을 만들지 않는다.

### 실측 (H2, `AuthTest` 13개)
- 같은 리프레시 토큰으로 8개 스레드가 동시에 요청하는 시도를 5라운드(요청 40건) 돌렸다. 매 라운드 성공은 정확히 1건, 라운드가 끝나면 그 가족의 ACTIVE 토큰은 0개였다.
- 변이 검사: 재사용 분기에서 가족 폐기 한 줄을 지우면 `이미_쓴_토큰을_다시_내면_...` 테스트가 실패한다. 테스트가 그 줄을 실제로 검증한다.
- 실제 jar 기동 후 curl 7단계: 토큰 없이 401, `X-Actor`만 위조해도 401, 로그인, 액세스로 감사 로그 200, 회전, 옛 토큰 재사용 401(가족 폐기 메시지), 그 뒤 최신 토큰도 401.

### 한계 (고치지 않았다)
- 경쟁에서 진 요청도 재사용으로 취급해 가족을 폐기한다. 네트워크 재시도로 같은 토큰이 두 번 가는 정상 사용자도 로그아웃된다. 유예 시간(예: 10초 안의 재요청은 같은 응답)을 두는 방식이 있지만 탈취 탐지가 느슨해져서 넣지 않았다.
- 액세스 토큰은 만료(15분)까지 즉시 폐기할 수 없다.
- HS256 단일 키다. 키 회전(kid)과 비대칭 서명은 없다.
- 로그인 시도 횟수 제한과 계정 잠금이 없다.
- 동시성 실측은 H2뿐이다. PostgreSQL에서도 같은 조건부 UPDATE가 행 락을 기다리므로 같게 동작할 것으로 보지만 돌려 보지 않았다.
- `/actuator/prometheus`, `/actuator/health`, Swagger UI는 인증 없이 열려 있다(스크랩과 학습용). 운영에서는 막아야 한다.

## 2. CI 보안 스캔 (`.gitlab-ci.yml`)

| 잡 | 도구 | 보는 곳 | 실패 조건 |
|---|---|---|---|
| secret-scan | Gitleaks | 커밋 이력 전체 | 1건 이상 |
| sast | Semgrep (p/java, p/secrets, p/owasp-top-ten) | src, Dockerfile, k8s, compose | 1건 이상 |
| dependency-scan | Trivy (pom.xml 전이 의존성) | CVE | HIGH 이상 (`.trivyignore` 제외) |

게이트가 실제로 막는지 따로 확인했다(임시 저장소).
- 옛 pom.xml로 Trivy → 종료 코드 1.
- 가짜 GitLab/Stripe 형식 키를 커밋한 저장소로 Gitleaks → 종료 코드 1. (AWS 문서 예제 키 `AKIA…EXAMPLE`은 Gitleaks가 예제로 보고 무시해서 검사 대상으로 쓸 수 없었다.)
- 문자열을 이어 붙인 SQL이 든 Java로 Semgrep `--error` → 종료 코드 1.
- 현재 코드는 셋 다 통과.

## 3. 잡은 것과 고친 것

의존성 112건은 대부분 Spring Boot 3.4.1(지원 종료 라인)이 끌고 온 것이다.
- Boot 3.4.1 → 3.5.16, springdoc 2.7.0 → 2.8.17. 올린 뒤 테스트 35개 모두 통과.
- Boot가 아직 낡은 버전을 관리하는 것은 pom 속성으로 덮었다: tomcat 10.1.62, jackson 2.21.9, postgresql 42.7.15, commons-lang3 3.18.0, log4j2 2.26.1. 속성이 없는 snappy-java 1.1.10.12, lz4-java 1.11.4는 `dependencyManagement`로 고정.
- 남은 2건(CVE-2026-47884 XsltView, CVE-2026-47890 SSE 뷰 조각)은 수정판이 Spring Framework 7.0.9뿐이다(Boot 4 메이저 업그레이드). 이 앱은 JSON REST만 쓰고 뷰 렌더링이 없어(소스 grep 0건) 예외로 두었고 `.trivyignore`에 사유와 만료일(2027-02-28)을 적었다. 도달 가능성을 실제로 공격해 본 것은 아니다.

SAST 4건은 모두 k8s 매니페스트였다. 앱, Postgres, Prometheus 컨테이너에 `allowPrivilegeEscalation: false`를 넣어 3건을 고치고, metrics-server의 `insecureSkipTLSVerify`(kind의 kubelet이 자체 서명 인증서라 업스트림도 같은 값)는 사유를 주석으로 달아 억제했다. Java 소스에는 수정 전에도 후에도 0건이었다. 인증 코드가 없던 때라 잡을 것이 없었다는 뜻이고, 새 인증 코드도 0건이다.

## 4. 실행

```bash
export ERP_JWT_SECRET='<32바이트 이상 무작위 문자열>'
export ERP_ADMIN_PASSWORD='<비밀번호>'
mvn spring-boot:run
curl -s -X POST localhost:18480/auth/login -H 'Content-Type: application/json' -d '{"username":"admin","password":"..."}'
```

k8s에서는 `kubectl -n erp create secret generic erp-auth --from-literal=ERP_JWT_SECRET=... --from-literal=ERP_ADMIN_PASSWORD=...`로 따로 만든다. 파드가 둘 이상이면 `ERP_JWT_SECRET`을 반드시 같은 값으로 줘야 한다(없으면 파드마다 무작위 키를 만들어 서로의 토큰을 거절한다).
