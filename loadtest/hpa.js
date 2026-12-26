import http from 'k6/http';
import { check } from 'k6';
import { Rate } from 'k6/metrics';
import { GATEWAY, bearer, summary } from './lib.js';

const serverErrors = new Rate('server_errors');

export const options = {
  scenarios: {
    browse: {
      executor: 'constant-arrival-rate',
      rate: Number(__ENV.RATE || 400),
      timeUnit: '1s',
      duration: __ENV.DURATION || '4m',
      preAllocatedVUs: 60,
      maxVUs: 300,
    },
  },
};

export default function () {
  const res = http.get(`${GATEWAY}/api/v1/campaigns?limit=20`, {
    headers: { Authorization: `Bearer ${bearer()}` },
    tags: { name: 'list_campaigns' },
  });
  serverErrors.add(res.status >= 500);
  check(res, { 'listed': (r) => r.status === 200 });
}

export const handleSummary = summary('hpa');
