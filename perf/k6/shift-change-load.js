import http from 'k6/http';
import { check, sleep } from 'k6';

export const options = {
  scenarios: {
    shift_change: {
      executor: 'ramping-vus',
      startVUs: 5,
      stages: [
        { duration: '10s', target: 25 },
        { duration: '20s', target: 50 },
        { duration: '10s', target: 0 },
      ],
    },
  },
  thresholds: {
    http_req_failed: ['rate<0.005'], // 99.5% availability SLO
    'http_req_duration{method:GET}': ['p(95)<300'], // GET p95 < 300ms SLO
    'http_req_duration{method:POST}': ['p(95)<500'], // POST p95 < 500ms SLO
  },
};

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080';

export default function () {
  const health = http.get(`${BASE_URL}/actuator/health`, { tags: { method: 'GET' } });
  check(health, { 'health 200': (r) => r.status === 200 });

  const metrics = http.get(`${BASE_URL}/actuator/info`, { tags: { method: 'GET' } });
  check(metrics, { 'info 200': (r) => r.status === 200 });

  sleep(0.1);
}
