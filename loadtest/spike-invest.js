import http from 'k6/http';
import { check } from 'k6';
import { Counter, Rate } from 'k6/metrics';
import { GATEWAY, bearer, key, seed, summary } from './lib.js';

const serverErrors = new Rate('server_errors');
const created = new Counter('investments_created');
const rejected = new Counter('investments_rejected_422');

export const options = {
  scenarios: {
    spike: {
      executor: 'constant-arrival-rate',
      rate: 10000,
      timeUnit: '60s',
      duration: '60s',
      preAllocatedVUs: 200,
      maxVUs: 800,
    },
  },
  thresholds: {
    server_errors: ['rate<0.01'],
  },
};

export default function () {
  const res = http.post(`${GATEWAY}/api/v1/campaigns/${seed.spikeCampaign}/investments`,
    JSON.stringify({ amountMinor: 100000 }), {
      headers: { Authorization: `Bearer ${bearer()}`, 'Content-Type': 'application/json', 'Idempotency-Key': key('spike') },
      tags: { name: 'spike' },
    });
  serverErrors.add(res.status >= 500);
  if (res.status === 201) {
    created.add(1);
  } else if (res.status === 422) {
    rejected.add(1);
  }
  check(res, { 'created or sold out': (r) => r.status === 201 || r.status === 422 });
}

export const handleSummary = summary('spike-invest');
