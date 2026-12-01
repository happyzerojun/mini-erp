# oidc: Keycloak OIDC + Spring 리소스 서버 + Spring Cloud Gateway 실습

로컬 실습이다. 실제 사내 SSO 연동이 아니다. AI와 함께 작성한 코드다. 설명과 실측은 [docs/OIDC-GATEWAY.md](../docs/OIDC-GATEWAY.md).

```bash
cp .env.example .env           # 값을 직접 정한다(.env 는 커밋하지 않는다)
mvn -DskipTests package        # common, resource-server, gateway (단위 테스트는 mvn test)
docker compose up -d --build   # keycloak :8180, gateway :8080 (resource 는 내부망, 호스트에 비공개)
docker compose -f docker-compose.yml -f docker-compose.exposed.yml up -d   # 우회 실험용: resource 를 :8081 에 연다

uv sync && uv run python scripts/exp_matrix.py     # 거부 실험 16종
uv run python scripts/exp_bypass.py                # 우회·헤더 위조
uv run python scripts/exp_latency.py               # JWKS 적중·미스, 게이트웨이 지연, 속도 제한
uv run python scripts/exp_rotation.py              # 키 로테이션
uv run python scripts/exp_logout.py                # 로그아웃·refresh
uv run python scripts/exp_break.py                 # JWKS 장애, 가짜 kid 폭주
cd e2e && npm i && npx playwright test             # Authorization Code + PKCE (설치된 Chrome 사용)
```

- 사용자: alice(ADMIN), bob(STOCK_MANAGER), carol(VIEWER). 비밀번호는 `.env` 의 `LAB_USER_PASSWORD`.
- 결과 JSON: `results/`. 스크립트는 Keycloak 실습 realm 의 서명 키와 설정을 바꾸므로(로테이션 실험) 실습 컨테이너에서만 돌린다.
- `/internal/**` 는 실험용 엔드포인트이고 인증이 없다.
