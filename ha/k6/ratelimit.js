// 주문 속도 제한 시험. 한도(초당 50건)보다 훨씬 많은 주문을 보낸다.
import http from 'k6/http';

const BASE = __ENV.BASE || 'http://nginx';
const RATE = parseInt(__ENV.RATE || '200');
const DURATION = __ENV.DURATION || '20s';

export const options = {
  scenarios: { orders: { executor: 'constant-arrival-rate', rate: RATE, timeUnit: '1s', duration: DURATION,
                         preAllocatedVUs: 50, maxVUs: 400 } },
  summaryTrendStats: ['avg', 'med', 'p(95)', 'p(99)', 'max'],
};

export default function () {
  http.post(`${BASE}/api/orders`, JSON.stringify({ itemId: 1 + Math.floor(Math.random() * 1000), qty: 1 }),
    { headers: { 'Content-Type': 'application/json' }, timeout: '10s' });
}
