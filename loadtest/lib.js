import http from 'k6/http';
import exec from 'k6/execution';

export const GATEWAY = __ENV.GATEWAY_URL || 'http://api-gateway:8000';
const TOKEN_URL = (__ENV.KEYCLOAK_REALM || 'http://keycloak:8180/realms/crowdinvest') + '/protocol/openid-connect/token';
const TOKEN_TTL_MS = 240000;

export const seed = JSON.parse(open('./seed.json'));

let token = null;
let issuedAt = 0;

export function user() {
  return seed.users[(exec.vu.idInTest - 1) % seed.users.length];
}

export function bearer(username) {
  const name = username || user();
  if (token === null || Date.now() - issuedAt > TOKEN_TTL_MS) {
    const res = http.post(TOKEN_URL, {
      grant_type: 'password',
      client_id: 'loadtest',
      username: name,
      password: seed.password,
    }, { tags: { name: 'token' } });
    token = res.json('access_token');
    issuedAt = Date.now();
  }
  return token;
}

export function key(prefix) {
  return `${prefix}-${exec.vu.idInTest}-${exec.scenario.iterationInTest}-${Date.now()}`;
}

export function summary(name) {
  return (data) => ({
    [`/out/${name}-summary.json`]: JSON.stringify(data, null, 2),
    stdout: `${name}: ${JSON.stringify(Object.fromEntries(Object.entries(data.metrics)
      .filter(([k]) => ['http_reqs', 'http_req_duration', 'http_req_failed', 'server_errors', 'rate_limited',
        'checks'].includes(k) || k.startsWith('http_req_duration{'))
      .map(([k, v]) => [k, v.values])))}\n`,
  });
}
