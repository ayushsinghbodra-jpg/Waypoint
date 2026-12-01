// Redirect-heavy load: every request follows an existing short link (HTTP 307, not followed).
//
//   k6 run -e BASE_URL=http://localhost:8080 loadtest/redirect.js
//
// Env: BASE_URL (default http://localhost:8080)  VUS (default 50)  DURATION (default 30s)
//      LINKS (how many links to create first, default 200)
import http from 'k6/http';
import { check } from 'k6';

const BASE = __ENV.BASE_URL || 'http://localhost:8080';
const VUS = parseInt(__ENV.VUS || '50');
const DURATION = __ENV.DURATION || '30s';

export const options = {
  scenarios: {
    // Lets the JVM and caches warm up; excluded from the thresholds and the numbers you report.
    warmup: { executor: 'constant-vus', vus: 10, duration: '10s', tags: { phase: 'warmup' } },
    measure: { executor: 'constant-vus', vus: VUS, duration: DURATION, startTime: '10s', tags: { phase: 'measure' } },
  },
  thresholds: {
    'http_req_failed{phase:measure}': ['rate<0.01'],
    'http_req_duration{phase:measure}': ['p(95)<250'],
    'checks{phase:measure}': ['rate>0.99'],
  },
};

export function setup() {
  const codes = [];
  const n = parseInt(__ENV.LINKS || '200');
  for (let i = 0; i < n; i++) {
    const res = http.post(`${BASE}/api/shorturl`, JSON.stringify({ url: `https://example.com/load/${i}` }),
      { headers: { 'Content-Type': 'application/json' } });
    if (res.status !== 201) throw new Error(`setup: create failed with ${res.status}: ${res.body}`);
    codes.push(res.json('response.code'));
  }
  return { codes };
}

export default function (data) {
  const code = data.codes[Math.floor(Math.random() * data.codes.length)];
  const res = http.get(`${BASE}/r/${code}`, { redirects: 0 });
  check(res, { 'is 307': (r) => r.status === 307 });
}
