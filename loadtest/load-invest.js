import http from 'k6/http';
import { check } from 'k6';
import { Rate } from 'k6/metrics';
import { GATEWAY, bearer, key, seed, summary } from './lib.js';

const serverErrors = new Rate('server_errors');

export const options = {
  scenarios: {
    invest: {
      executor: 'constant-arrival-rate',
      rate: Number(__ENV.RATE || 500),
      timeUnit: '1s',
      duration: __ENV.DURATION || '10m',
      preAllocatedVUs: 200,
      maxVUs: 600,
    },
  },
  thresholds: {
    'http_req_duration{name:invest}': ['p(95)<200', 'p(99)<500'],
    server_errors: ['rate<0.005'],
  },
};

export default function () {
  const campaign = seed.investCampaigns[Math.floor(Math.random() * seed.investCampaigns.length)];
  const res = http.post(`${GATEWAY}/api/v1/campaigns/${campaign}/investments`, JSON.stringify({ amountMinor: 100000 }), {
    headers: { Authorization: `Bearer ${bearer()}`, 'Content-Type': 'application/json', 'Idempotency-Key': key('inv') },
    tags: { name: 'invest' },
  });
  serverErrors.add(res.status >= 500);
  check(res, { 'created': (r) => r.status === 201 });
}

export const handleSummary = summary('load-invest');
