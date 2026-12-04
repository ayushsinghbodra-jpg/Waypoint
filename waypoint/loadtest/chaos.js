// Steady redirect load for chaos experiments (see loadtest/chaos/run_chaos.py).
//
// An OPEN workload: requests arrive at a fixed rate whether or not earlier ones have finished, like real
// users. (A closed loop of VUs would slow down by itself when the service stalls and hide the damage.)
// Each request has a 5 s timeout, so a hung request counts as a failure, as it would to a user.
//
// Env: BASE_URL, RATE (req/s, default 800), DURATION (default 110s), LINKS (default 200), RUN_ID,
//      MISS_RATIO (share of requests for random codes that do not exist: each is a cache miss plus a database lookup, like bots probing),
//      T_KILL_MS / T_RESTORE_MS (epoch ms; only used to label requests before / outage / after).
import http from 'k6/http';
import { Counter } from 'k6/metrics';

const BASE = __ENV.BASE_URL || 'http://localhost:8080';
const RATE = parseInt(__ENV.RATE || '800');
const RUN_ID = __ENV.RUN_ID || 'run';
const T_KILL = parseInt(__ENV.T_KILL_MS || '0');
const T_RESTORE = parseInt(__ENV.T_RESTORE_MS || '0');

http.setResponseCallback(http.expectedStatuses(307, 404));   // 404 is the right answer for a code that does not exist
const MISS_RATIO = parseFloat(__ENV.MISS_RATIO || '0');
const redirectsOk = new Counter('redirects_ok');

const phases = ['before', 'outage', 'after'];
export const options = {
  scenarios: {
    steady: {
      executor: 'constant-arrival-rate',
      rate: RATE, timeUnit: '1s', duration: __ENV.DURATION || '110s',
      preAllocatedVUs: 200, maxVUs: 3000,
    },
  },
  // Never fails the run: these exist only so per-phase numbers appear in the exported summary.
  thresholds: Object.assign({}, ...phases.flatMap((p) => [
    { [`http_req_duration{phase:${p}}`]: ['p(95)<1000000'] },
    { [`http_req_failed{phase:${p}}`]: ['rate<=1'] },
    { [`http_req_failed{phase:${p},kind:hit}`]: ['rate<=1'] },
    { [`http_req_duration{phase:${p},kind:hit}`]: ['p(95)<1000000'] },
  ])),
};

export function setup() {
  const codes = [];
  const n = parseInt(__ENV.LINKS || '200');
  for (let i = 0; i < n; i++) {
    const res = http.post(`${BASE}/api/shorturl`, JSON.stringify({ url: `https://example.com/chaos/${RUN_ID}/${i}` }),
      { headers: { 'Content-Type': 'application/json' } });
    if (res.status !== 201) throw new Error(`setup: create failed with ${res.status}: ${res.body}`);
    codes.push(res.json('response.code'));
  }
  codes.forEach((c) => http.get(`${BASE}/r/${c}`, { redirects: 0 })); // warm the cache (and the JIT)
  return { codes };
}

export default function (data) {
  const now = Date.now();
  const phase = now < T_KILL ? 'before' : now < T_RESTORE ? 'outage' : 'after';
  if (Math.random() < MISS_RATIO) {
    http.get(`${BASE}/r/miss-${Math.random().toString(36).slice(2, 12)}`, { redirects: 0, timeout: '5s', tags: { phase, kind: 'miss' } });
    return;
  }
  const code = data.codes[Math.floor(Math.random() * data.codes.length)];
  const res = http.get(`${BASE}/r/${code}`, { redirects: 0, timeout: '5s', tags: { phase, kind: 'hit' } });
  if (res.status === 307) redirectsOk.add(1);
}
