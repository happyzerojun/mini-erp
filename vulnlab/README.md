# vulnlab: 의도적으로 취약한 실습 앱

경고: 이 디렉터리의 앱은 취약점을 일부러 넣은 실습용이다. 운영 서버, 공용 네트워크, 외부에 열린 포트에 올리지 않는다.
`vulnerable` 프로파일은 SQL 인젝션, IDOR, XSS, 약한 JWT, 약한 해시를 그대로 가진다. 이 브랜치(`feat/vuln-assessment`)는 main 에 병합하지 않는다.
진단 대상은 내 로컬 컨테이너 안의 이 앱뿐이다. 외부 사이트나 타인의 서비스를 스캔하지 않는다.

## 구성

| 프로파일 | 의미 | 이미지 |
| --- | --- | --- |
| `vulnerable` | 취약 버전 (Spring Boot 3.4.1) | `vulnlab:vuln` |
| `hardened` | 수정 버전 (Spring Boot 3.5.16) | `vulnlab:fixed` |

URL 은 두 프로파일이 같다. 같은 스캔을 양쪽에 돌려 전후를 비교하기 위해서다.

## 실행

```bash
./scripts/build.sh
docker network create vulnlab-net
docker run -d --name vulnlab-vuln --network vulnlab-net -e SPRING_PROFILES_ACTIVE=vulnerable -p 127.0.0.1:18601:8080 vulnlab:vuln
docker run -d --name vulnlab-fixed --network vulnlab-net -e SPRING_PROFILES_ACTIVE=hardened -e LAB_JWT_SECRET=$(python3 -c "import secrets;print(secrets.token_hex(32))") -p 127.0.0.1:18602:8080 vulnlab:fixed
python3 scripts/repro.py http://127.0.0.1:18601 vuln
python3 scripts/repro.py http://127.0.0.1:18602 fixed
```

포트는 127.0.0.1 에만 바인딩한다. `repro.py` 는 로컬 주소가 아니면 실행을 거부한다.

## 테스트

```bash
mvn -Dboot.version=3.5.16 test
```

같은 공격 12개를 두 프로파일에 던진다. 취약 프로파일에서는 성공해야 통과하고, 하드닝 프로파일에서는 차단돼야 통과한다.

## 결과 파일

`results/` 에 수동 재현 결과(repro_*.json), Semgrep, Trivy 요약, ZAP 리포트, sqlmap 로그를 남겼다.
해석과 한계는 [docs/VULN-ASSESSMENT.md](../docs/VULN-ASSESSMENT.md) 에 있다.
