// 망가뜨리기용 변형: 느린 쿼리(커넥션을 오래 쥐는 요청)를 SLOW_FRAC 비율로 섞고, 느린 요청과 나머지의 지연을 따로 집계한다.
// 주문(출고)·재고 API 부하 시험. 시나리오는 MODE 로 고른다.
//   ramp  : 도착률을 단계별로 올려 포화점(무릎)을 찾는다 (RAMP_STEPS="200,400,...", STEP_SECONDS)
//   const : 목표 TPS(RATE)를 DURATION 동안 일정하게 유지한다
// 한 번의 반복 = 요청 한 건이라 도착률이 곧 TPS 다. 혼합: 재고 조회 60%, 수불 조회 5%, 출고 25%, 입고 10%.
import http from 'k6/http';
import { check } from 'k6';
import { Counter, Rate } from 'k6/metrics';

const BASE = __ENV.BASE || 'http://localhost:18480';
const MODE = __ENV.MODE || 'const';
const RATE = parseInt(__ENV.RATE || '300');
const DURATION = __ENV.DURATION || '60s';
const ITEMS = parseInt(__ENV.ITEMS || '200');
const STEPS = (__ENV.RAMP_STEPS || '200,400,600,800,1000,1200').split(',').map(Number);
const STEP_SECONDS = __ENV.STEP_SECONDS || '30s';
const FIXED = __ENV.ITEM_ID_FILE ? JSON.parse(open(__ENV.ITEM_ID_FILE)) : null;   // 미리 수불을 쌓아 둔 품목 ID 목록(있으면 품목을 새로 만들지 않는다)
const SLOW_FRAC = parseFloat(__ENV.SLOW_FRAC || '0');
const SLOW_MS = parseInt(__ENV.SLOW_MS || '500');

const bizConflict = new Counter('business_409');
const unexpected = new Counter('unexpected_status');
const ok = new Rate('ok_rate');

const scenarios = MODE === 'ramp' ? {
  ramp: { executor: 'ramping-arrival-rate', startRate: STEPS[0], timeUnit: '1s', preAllocatedVUs: 300, maxVUs: 2000,
          stages: STEPS.map((t) => ({ target: t, duration: STEP_SECONDS })) },
} : {
  steady: { executor: 'constant-arrival-rate', rate: RATE, timeUnit: '1s', duration: DURATION, preAllocatedVUs: 300, maxVUs: 2000 },
};

export const options = {
  scenarios,
  summaryTrendStats: ['avg', 'med', 'p(90)', 'p(95)', 'p(99)', 'max'],
  thresholds: { http_req_duration: ['p(95)<200', 'p(99)<500'], http_req_failed: ['rate<0.01'],
                'http_req_duration{ep:normal}': ['p(95)<200', 'p(99)<500'], 'http_req_duration{ep:slow}': ['max>=0'] },   // 목표 SLO(통과/실패 판정이 아니라 요약에 남기는 용도)
};

export function setup() {
  const login = http.post(`${BASE}/auth/login`, JSON.stringify({ username: 'admin', password: __ENV.ERP_ADMIN_PASSWORD }), { headers: { 'Content-Type': 'application/json' } });
  const token = login.json('accessToken');
  const H = { headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${token}` } };
  if (FIXED) return { token, ids: FIXED };
  const run = Date.now().toString(36);
  const ids = [];
  for (let i = 0; i < ITEMS; i++) {
    const r = http.post(`${BASE}/api/items`, JSON.stringify({ code: `LT-${run}-${i}`, name: `부하품목${i}`, standardCost: 1000 }), H);
    ids.push(r.json('id'));
  }
  for (const id of ids) http.post(`${BASE}/api/stock/receipts`, JSON.stringify({ itemId: id, qty: 50000000, unitCost: 1000 }), H);
  return { token, ids };
}

export default function (data) {
  const H = { headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${data.token}` } };
  const id = data.ids[Math.floor(Math.random() * data.ids.length)];
  const r = Math.random();
  let res;
  const T = { tags: { ep: 'normal' } };
  const HN = { headers: H.headers, tags: { ep: 'normal' } };
  if (r < SLOW_FRAC) res = http.get(`${BASE}/api/reports/slow?ms=${SLOW_MS}`, { headers: H.headers, tags: { ep: 'slow' } });
  else if (r < 0.60) res = http.get(`${BASE}/api/stocks/${id}`, HN);
  else if (r < 0.65) res = http.get(`${BASE}/api/stock-ledger?itemId=${id}`, HN);
  else if (r < 0.90) res = http.post(`${BASE}/api/stock/shipments`, JSON.stringify({ itemId: id, qty: 1, unitPrice: 2000, strategy: 'CONDITIONAL' }), HN);
  else res = http.post(`${BASE}/api/stock/receipts`, JSON.stringify({ itemId: id, qty: 1, unitCost: 1000 }), HN);
  if (res.status === 409) { bizConflict.add(1); ok.add(true); return; }
  const good = res.status === 200;
  if (!good) unexpected.add(1);
  ok.add(good);
  check(res, { 'status 200': (x) => x.status === 200 });
}
