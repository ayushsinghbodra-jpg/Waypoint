// Mixed read/write load: 85% follow an existing link, 10% create a link, 5% follow a code that does not exist.
//
//   k6 run -e BASE_URL=http://localhost:8080 loadtest/mixed.js
//
// Env: BASE_URL, VUS (default 50), DURATION (default 30s), LINKS (default 200)
import http from 'k6/http';
import { check } from 'k6';

const BASE = __ENV.BASE_URL || 'http://localhost:8080';
const VUS = parseInt(__ENV.VUS || '50');
const DURATION = __ENV.DURATION || '30s';

// 404s are an expected part of this workload, not failures.
http.setResponseCallback(http.expectedStatuses(201, 307, 404));

export const options = {
  scenarios: {
    warmup: { executor: 'constant-vus', vus: 10, duration: '10s', tags: { phase: 'warmup' } },
    measure: { executor: 'constant-vus', vus: VUS, duration: DURATION, startTime: '10s', tags: { phase: 'measure' } },
  },
  thresholds: {
    'http_req_failed{phase:measure}': ['rate<0.01'],
    'http_req_duration{phase:measure,op:redirect}': ['p(95)<250'],
    'http_req_duration{phase:measure,op:create}': ['p(95)<500'],
    'checks{phase:measure}': ['rate>0.99'],
  },
};

export function setup() {
  const codes = [];
  const n = parseInt(__ENV.LINKS || '200');
  for (let i = 0; i < n; i++) {
    const res = http.post(`${BASE}/api/shorturl`, JSON.stringify({ url: `https://example.com/mixed/${i}` }),
      { headers: { 'Content-Type': 'application/json' } });
    if (res.status !== 201) throw new Error(`setup: create failed with ${res.status}: ${res.body}`);
    codes.push(res.json('response.code'));
  }
  return { codes };
}

export default function (data) {
  const roll = Math.random();
  if (roll < 0.85) {
    const code = data.codes[Math.floor(Math.random() * data.codes.length)];
    const res = http.get(`${BASE}/r/${code}`, { redirects: 0, tags: { op: 'redirect' } });
    check(res, { 'redirect is 307': (r) => r.status === 307 });
  } else if (roll < 0.95) {
    const res = http.post(`${BASE}/api/shorturl`,
      JSON.stringify({ url: `https://example.com/new/${__VU}/${__ITER}` }),
      { headers: { 'Content-Type': 'application/json' }, tags: { op: 'create' } });
    check(res, { 'create is 201': (r) => r.status === 201 });
  } else {
    const res = http.get(`${BASE}/r/zz${__VU}x${__ITER}`, { redirects: 0, tags: { op: 'miss' } });
    check(res, { 'miss is 404': (r) => r.status === 404 });
  }
}
