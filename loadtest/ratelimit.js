import http from 'k6/http';
import { check } from 'k6';
import { Rate } from 'k6/metrics';
import { GATEWAY, bearer, seed, summary } from './lib.js';

const rateLimited = new Rate('rate_limited');
const serverErrors = new Rate('server_errors');

export const options = {
  scenarios: {
    burst: {
      executor: 'constant-arrival-rate',
      rate: 300,
      timeUnit: '1s',
      duration: '30s',
      preAllocatedVUs: 50,
      maxVUs: 200,
    },
  },
  thresholds: {
    rate_limited: ['rate>0.5'],
    server_errors: ['rate<0.005'],
  },
};

export default function () {
  const res = http.get(`${GATEWAY}/api/v1/investments?limit=1`, {
    headers: { Authorization: `Bearer ${bearer(seed.users[0])}` },
    tags: { name: 'list_investments' },
  });
  rateLimited.add(res.status === 429);
  serverErrors.add(res.status >= 500);
  check(res, { '200 or 429': (r) => r.status === 200 || r.status === 429 });
  if (res.status === 429) {
    check(res, { 'Retry-After present': (r) => r.headers['Retry-After'] !== undefined });
  }
}

export const handleSummary = summary('ratelimit');
