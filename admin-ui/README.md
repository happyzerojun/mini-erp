# admin-ui: 미니 ERP 관리 화면

AI와 함께 작성한 코드다. 설계와 검증은 직접 했다. 프론트엔드는 보조 수준이고, 연동 품질(토큰 갱신, 409, 중복 제출, 느림·오프라인)에 집중했다.
백엔드는 실제 mini-erp 가 아니라 OpenAPI 계약(`api/openapi.yaml`)을 구현한 목 서버다. 설명과 실측은 [docs/ADMIN-UI.md](../docs/ADMIN-UI.md).

```bash
npm install
npm run mock            # 목 서버 :4010 (admin / admin-pass, 실습용 값)
npm run dev             # 화면 :5173
npm test                # Vitest + RTL + MSW 24개
npm run e2e             # Playwright 3개 (설치된 Chrome 사용, 목 서버와 dev 서버를 스스로 띄운다)
npx playwright test -c playwright.exp.config.ts   # 실험 9개(1만 행 렌더, 느림·오프라인)
npm run gen:api         # OpenAPI → src/api/schema.d.ts
node scripts/lighthouse.mjs <label>               # 빌드 후, 목 서버 실행 상태에서
```
