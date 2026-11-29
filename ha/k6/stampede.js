// 캐시 스탬피드 시험. 인기 키를 지운 직후 동시 요청 N건을 보내고, DB 조회가 몇 번 일어났는지 센다.
import http from 'k6/http';

const BASE = __ENV.BASE || 'http://nginx';
const N = parseInt(__ENV.N || '200');
const APPS = ['http://app1:8080', 'http://app2:8080'];

export const options = {
  scenarios: { burst: { executor: 'per-vu-iterations', vus: N, iterations: 1, maxDuration: '30s' } },
  summaryTrendStats: ['avg', 'med', 'p(95)', 'max'],
};

export function setup() {
  for (const a of APPS) http.post(`${a}/admin/reset`);
  http.post(`${APPS[0]}/admin/evict/1`);
}

export default function () {
  http.get(`${BASE}/api/items/1`);
}

export function teardown() {
  let loads = 0, fallbacks = 0, waits = 0;
  for (const a of APPS) {
    const s = http.get(`${a}/stats`).json();
    loads += s.dbLoads; fallbacks += s.waitFallbacks; waits += s.lockWaits;
  }
  console.log(`RESULT dbLoads=${loads} lockWaits=${waits} waitFallbacks=${fallbacks}`);
}
