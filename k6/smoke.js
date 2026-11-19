// Smoke test de order-control: GET /api/orders contra BASE_URL.
// Uso: k6 run -e BASE_URL=http://localhost:8080 k6/smoke.js
import http from 'k6/http';
import { check, sleep } from 'k6';

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080';

export const options = {
  vus: 5,
  duration: '30s',
  thresholds: {
    http_req_duration: ['p(95)<500'],
    http_req_failed: ['rate<0.01'],
  },
};

export default function () {
  const res = http.get(`${BASE_URL}/api/orders`);
  check(res, {
    'status 200': (r) => r.status === 200,
    'responde una lista': (r) => Array.isArray(r.json()),
  });
  sleep(1);
}
