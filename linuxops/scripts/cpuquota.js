// CPUQuota 시험용: 인증 없는 헬스 엔드포인트에 일정한 도착률로 요청한다(nginx TLS 경유).
import http from 'k6/http';
export const options = {
  insecureSkipTLSVerify: true,
  scenarios: { s: { executor: 'constant-arrival-rate', rate: parseInt(__ENV.RATE || '1500'), timeUnit: '1s', duration: '25s', preAllocatedVUs: 200, maxVUs: 1000 } },
  summaryTrendStats: ['med', 'p(95)', 'p(99)', 'max'],
};
export default function () { http.get('https://127.0.0.1:18443/actuator/health'); }
