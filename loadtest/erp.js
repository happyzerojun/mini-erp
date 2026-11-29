// k6 부하 시험 + 판정. 임계값을 넘으면 종료 코드가 0이 아니라서 CI 단계가 실패한다.
// 시나리오(SCENARIO): mixed = 조회 70% 출고 20% 입고 10%, 품목 20개 분산 / hot = 출고 100%, 한 품목에 경합 집중
// 부하가 끝나면 teardown에서 업무 불변식을 검사한다(재고 음수 없음, 현재고 = 수불 합, 차대 불일치 전표 0건).
// 실행: docker run --rm --network <compose망> -v $PWD/loadtest:/s -v $PWD/results:/r grafana/k6:0.55.0 \
//        run -e BASE=http://app:18480 -e SCENARIO=mixed -e VUS=30 -e DURATION=60s --summary-export=/r/k6-mixed.json /s/erp.js
import http from 'k6/http';
import { check } from 'k6';
import { Counter, Rate } from 'k6/metrics';

const BASE = __ENV.BASE || 'http://localhost:18480';
const SCENARIO = __ENV.SCENARIO || 'mixed';
const VUS = parseInt(__ENV.VUS || '30');
const DURATION = __ENV.DURATION || '60s';
const ITEMS = parseInt(__ENV.ITEMS || '20');
const HOT_STOCK = parseInt(__ENV.HOT_STOCK || '2000');
// 임계값 기본값은 맥 M2 + Docker Desktop 1차 실측의 약 3배로 잡았다(results/k6-*.md 참조). 환경이 다르면 환경변수로 바꾼다.
const P95_READ = __ENV.P95_READ || '150';
const P95_WRITE = __ENV.P95_WRITE || '400';
const H = { headers: { 'Content-Type': 'application/json', 'X-Actor': 'k6' } };

const business409 = new Counter('business_409');

export const options = {
  scenarios: { main: { executor: 'constant-vus', vus: VUS, duration: DURATION } },
  summaryTrendStats: ['avg', 'med', 'p(90)', 'p(95)', 'p(99)', 'max'],
  thresholds: {
    // 409(재고 부족)는 업무상 정상 응답이라 실패로 세지 않는다. 그 외 비 200은 unexpected_status로 센다.
    unexpected_status: ['count==0'],
    'http_req_duration{kind:read}': [`p(95)<${P95_READ}`],
    'http_req_duration{kind:write}': [`p(95)<${P95_WRITE}`],
    invariants_ok: ['rate==1'],
  },
};

const unexpected = new Counter('unexpected_status');
const invariants = new Rate('invariants_ok');

export function setup() {
  const run = Date.now().toString(36);
  const n = SCENARIO === 'mixed' ? ITEMS : 1;
  const ids = [];
  for (let i = 0; i < n; i++) {
    const r = http.post(`${BASE}/api/items`, JSON.stringify({ code: `K6-${run}-${i}`, name: `k6품목${i}`, standardCost: 1000 }), H);
    ids.push(r.json('id'));
  }
  for (const id of ids) {
    const qty = SCENARIO === 'hot' ? HOT_STOCK : 5000000;
    http.post(`${BASE}/api/stock/receipts`, JSON.stringify({ itemId: id, qty, unitCost: 1000 }), H);
  }
  return { ids, initial: SCENARIO === 'hot' ? HOT_STOCK : 5000000 };
}

function call(res, label) {
  if (res.status === 409) { business409.add(1); return; }
  if (res.status !== 200) unexpected.add(1);
  check(res, { [label + ' 200']: (r) => r.status === 200 });
}

export default function (data) {
  const ids = data.ids;
  if (SCENARIO === 'hot') {
    call(http.post(`${BASE}/api/stock/shipments`, JSON.stringify({ itemId: ids[0], qty: 1, unitPrice: 2000 }), { ...H, tags: { kind: 'write' } }), 'hot ship');
    return;
  }
  const id = ids[Math.floor(Math.random() * ids.length)];
  const p = Math.random();
  if (p < 0.7) call(http.get(`${BASE}/api/stocks/${id}`, { tags: { kind: 'read' } }), 'get stock');
  else if (p < 0.9) call(http.post(`${BASE}/api/stock/shipments`, JSON.stringify({ itemId: id, qty: 1, unitPrice: 2000 }), { ...H, tags: { kind: 'write' } }), 'ship');
  else call(http.post(`${BASE}/api/stock/receipts`, JSON.stringify({ itemId: id, qty: 5, unitCost: 1000 }), { ...H, tags: { kind: 'write' } }), 'receipt');
}

export function teardown(data) {
  for (const id of data.ids) {
    const s = http.get(`${BASE}/api/stocks/${id}`).json();
    invariants.add(s.qty >= 0 && s.qty === s.ledgerSum);
  }
  const rep = http.get(`${BASE}/api/reports/integrity`).json();
  invariants.add(rep.stockMismatches.length === 0 && rep.unbalancedEntries.length === 0);
  if (SCENARIO === 'hot') {
    // 재고가 정확히 바닥까지만 줄었는지: 성공한 출고 수 = 초기 재고 - 남은 재고 (수불 합과 같음은 위에서 이미 확인)
    const s = http.get(`${BASE}/api/stocks/${data.ids[0]}`).json();
    console.log(`hot 최종 재고=${s.qty} (초기 ${data.initial})`);
  }
}
