import http from 'k6/http';
import { check } from 'k6';
import exec from 'k6/execution';
import { Rate } from 'k6/metrics';
import { GATEWAY, bearer, key, seed, summary } from './lib.js';

const serverErrors = new Rate('server_errors');

export const options = {
  scenarios: {
    orders: {
      executor: 'constant-arrival-rate',
      rate: Number(__ENV.RATE || 200),
      timeUnit: '1s',
      duration: __ENV.DURATION || '5m',
      preAllocatedVUs: 100,
      maxVUs: 400,
    },
  },
  thresholds: {
    'http_req_duration{name:place_order}': ['p(95)<100'],
    server_errors: ['rate<0.005'],
  },
};

export default function () {
  const side = exec.scenario.iterationInTest % 2 === 0 ? 'SELL' : 'BUY';
  const res = http.post(`${GATEWAY}/api/v1/instruments/${seed.instrument}/orders`, JSON.stringify({
    side,
    type: 'LIMIT',
    priceMinor: 100000,
    quantity: 1,
  }), {
    headers: { Authorization: `Bearer ${bearer()}`, 'Content-Type': 'application/json', 'Idempotency-Key': key('ord') },
    tags: { name: 'place_order' },
  });
  serverErrors.add(res.status >= 500);
  check(res, { 'accepted': (r) => r.status === 202 });
}

export const handleSummary = summary('load-orders');
