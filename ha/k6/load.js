// 읽기·쓰기 혼합 부하. 장애를 일으키는 동안 오류율과 전환 시간을 잰다.
//   READ_RATE 조회/초 (80% 는 인기 품목 20개, 20% 는 전체 1000개 중 무작위), WRITE_RATE 주문/초
import http from 'k6/http';
import { Counter } from 'k6/metrics';

const BASE = __ENV.BASE || 'http://nginx';
const READ_RATE = parseInt(__ENV.READ_RATE || '150');
const WRITE_RATE = parseInt(__ENV.WRITE_RATE || '20');
const DURATION = __ENV.DURATION || '90s';
const H = { headers: { 'Content-Type': 'application/json' }, timeout: '10s' };

export const options = {
  scenarios: {
    reads: { executor: 'constant-arrival-rate', rate: READ_RATE, timeUnit: '1s', duration: DURATION,
             preAllocatedVUs: 60, maxVUs: 300, exec: 'read' },
    writes: { executor: 'constant-arrival-rate', rate: WRITE_RATE, timeUnit: '1s', duration: DURATION,
              preAllocatedVUs: 30, maxVUs: 300, exec: 'write' },
  },
  summaryTrendStats: ['avg', 'med', 'p(90)', 'p(95)', 'p(99)', 'max'],
};

export function read() {
  const id = Math.random() < 0.8 ? 1 + Math.floor(Math.random() * 20) : 1 + Math.floor(Math.random() * 1000);
  http.get(`${BASE}/api/items/${id}`, { timeout: '10s', tags: { type: 'read' } });
}

export function write() {
  const id = 1 + Math.floor(Math.random() * 1000);
  http.post(`${BASE}/api/orders`, JSON.stringify({ itemId: id, qty: 1 }), { ...H, tags: { type: 'write' } });
}
