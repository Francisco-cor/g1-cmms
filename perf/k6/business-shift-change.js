import http from 'k6/http';
import { check, sleep } from 'k6';

/**
 * E3 Authenticated 70/30 Business Shift-Change Load Test against real PostgreSQL 17 with FORCED RLS (g1_app).
 * Requires backend started with SPRING_PROFILES_ACTIVE=bench G1_CSRF_ENABLED=false G1_RATELIMIT_RPM=100000
 */
export const options = {
  scenarios: {
    business_shift_change: {
      executor: 'ramping-vus',
      startVUs: 5,
      stages: [
        { duration: '8s', target: 20 },
        { duration: '16s', target: 30 },
        { duration: '6s', target: 0 },
      ],
    },
  },
  thresholds: {
    http_req_failed: ['rate<0.005'], // 99.5% availability SLO
    'http_req_duration{method:GET}': ['p(95)<300'], // GET p95 < 300ms SLO
    'http_req_duration{method:POST}': ['p(95)<500'], // POST p95 < 500ms SLO
  },
};

const BASE_URL = __ENV.BASE_URL || 'http://localhost:18081';
const HEADERS = {
  Authorization: 'Bearer bench-demo-admin',
  'Content-Type': 'application/json',
};

export function setup() {
  const assetsRes = http.get(`${BASE_URL}/api/v1/assets?limit=40`, { headers: HEADERS });
  check(assetsRes, { 'setup loaded assets': (r) => r.status === 200 });
  const body = assetsRes.json();
  const assetIds = body.items.map((a) => a.id);
  return { assetIds };
}

export default function (data) {
  const roll = Math.random();
  const assetId = data.assetIds[Math.floor(Math.random() * data.assetIds.length)];

  if (roll < 0.25) {
    const res = http.get(`${BASE_URL}/api/v1/assets?limit=25`, { headers: HEADERS, tags: { method: 'GET', op: 'list_assets' } });
    check(res, { 'GET assets 200': (r) => r.status === 200 });
  } else if (roll < 0.50) {
    const res = http.get(`${BASE_URL}/api/v1/work-orders`, { headers: HEADERS, tags: { method: 'GET', op: 'list_wos' } });
    check(res, { 'GET work-orders 200': (r) => r.status === 200 });
  } else if (roll < 0.62) {
    const res = http.get(`${BASE_URL}/api/v1/reports/kpis`, { headers: HEADERS, tags: { method: 'GET', op: 'kpis' } });
    check(res, { 'GET kpis 200': (r) => r.status === 200 });
  } else if (roll < 0.70) {
    const res = http.get(`${BASE_URL}/api/v1/parts`, { headers: HEADERS, tags: { method: 'GET', op: 'list_parts' } });
    check(res, { 'GET parts 200': (r) => r.status === 200 });
  } else {
    // 30% Writes: Create WorkOrder with Idempotency-Key + Approve transition
    const key = `k6-${__VU}-${__ITER}-${Date.now()}`;
    const createRes = http.post(
      `${BASE_URL}/api/v1/work-orders`,
      JSON.stringify({
        assetId,
        type: 'CORRECTIVE',
        title: `Shift check alert VU-${__VU}`,
        priority: 'MEDIUM',
      }),
      {
        headers: { ...HEADERS, 'Idempotency-Key': key },
        tags: { method: 'POST', op: 'create_wo' },
      },
    );
    const createdOk = check(createRes, { 'POST work-order 201': (r) => r.status === 201 });
    if (createdOk) {
      const woId = createRes.json().id;
      const transRes = http.post(
        `${BASE_URL}/api/v1/work-orders/${woId}/transitions`,
        JSON.stringify({ to: 'APPROVED', note: 'k6 auto-approve' }),
        { headers: HEADERS, tags: { method: 'POST', op: 'transition_wo' } },
      );
      check(transRes, { 'POST transition 200': (r) => r.status === 200 });
    }
  }

  sleep(0.05);
}
