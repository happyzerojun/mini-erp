// k6 부하 시험. 시나리오는 SCENARIO 환경 변수로 고른다.
//   mixed  : 조회 70% + 출고 20% + 입고 10%, 품목 20개에 고르게 분산
//   hot    : 출고 100%, 전부 한 품목(인기 품목 한 행에 경합 집중). STRATEGY 로 CONDITIONAL / PESSIMISTIC / OPTIMISTIC 선택
//   ledger : 수불 이력 조회만(GET /api/stock-ledger). 한 품목에 수불이 쌓인 상태에서 인덱스·응답 크기 영향을 본다
// 실행 예: docker run --rm -v ${PWD}/loadtest:/s -v ${PWD}/results:/r grafana/k6 run -e SCENARIO=mixed -e VUS=30 -e DURATION=60s --summary-export=/r/xxx.json /s/erp.js
import http from 'k6/http';
import { check } from 'k6';
import { Counter } from 'k6/metrics';

const BASE = __ENV.BASE || 'http://host.docker.internal:18081';
const SCENARIO = __ENV.SCENARIO || 'mixed';
const STRATEGY = __ENV.STRATEGY || 'CONDITIONAL';
const VUS = parseInt(__ENV.VUS || '20');
const DURATION = __ENV.DURATION || '60s';
const ITEMS = parseInt(__ENV.ITEMS || '20');
const LEDGER_ROWS = parseInt(__ENV.LEDGER_ROWS || '0');   // ledger 시나리오에서 한 품목에 미리 쌓을 입고 건수
const H = { headers: { 'Content-Type': 'application/json', 'X-Actor': 'k6' } };

const ok409 = new Counter('business_409');
const unexpected = new Counter('unexpected_status');

export const options = {
  scenarios: {
    main: { executor: 'constant-vus', vus: VUS, duration: DURATION },
  },
  // 임계값은 통과/실패 판정용이 아니라 요약에 p95 를 항상 남기려는 용도다
  summaryTrendStats: ['avg', 'med', 'p(90)', 'p(95)', 'p(99)', 'max'],
};

export function setup() {
  const run = Date.now().toString(36);
  const ids = [];
  const n = SCENARIO === 'mixed' ? ITEMS : 1;
  for (let i = 0; i < n; i++) {
    const r = http.post(`${BASE}/api/items`, JSON.stringify({ code: `K6-${run}-${i}`, name: `k6품목${i}`, standardCost: 1000 }), H);
    ids.push(r.json('id'));
  }
  for (const id of ids) {
    // 재고를 넉넉히 채워 둔다. 시험 중 409 가 업무상 재고 부족이 아니게 하려는 것이다.
    http.post(`${BASE}/api/stock/receipts`, JSON.stringify({ itemId: id, qty: 5000000, unitCost: 1000 }), H);
  }
  if (SCENARIO === 'ledger') {
    for (let i = 0; i < LEDGER_ROWS; i++) {
      http.post(`${BASE}/api/stock/receipts`, JSON.stringify({ itemId: ids[0], qty: 1, unitCost: 1000 }), H);
    }
  }
  return { ids };
}

function track(res, label) {
  if (res.status === 409) { ok409.add(1); return; }
  if (res.status !== 200) { unexpected.add(1); }
  check(res, { [label + ' 200']: (r) => r.status === 200 });
}

export default function (data) {
  const ids = data.ids;
  if (SCENARIO === 'hot') {
    const r = http.post(`${BASE}/api/stock/shipments`, JSON.stringify({ itemId: ids[0], qty: 1, unitPrice: 2000, strategy: STRATEGY }), H);
    track(r, 'hot ship');
  } else if (SCENARIO === 'ledger') {
    const r = http.get(`${BASE}/api/stock-ledger?itemId=${ids[0]}`);
    track(r, 'ledger');
  } else {
    const id = ids[Math.floor(Math.random() * ids.length)];
    const p = Math.random();
    if (p < 0.7) track(http.get(`${BASE}/api/stocks/${id}`), 'get stock');
    else if (p < 0.9) track(http.post(`${BASE}/api/stock/shipments`, JSON.stringify({ itemId: id, qty: 1, unitPrice: 2000 }), H), 'ship');
    else track(http.post(`${BASE}/api/stock/receipts`, JSON.stringify({ itemId: id, qty: 5, unitCost: 1000 }), H), 'receipt');
  }
}
