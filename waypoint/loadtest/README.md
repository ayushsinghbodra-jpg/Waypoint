# Load tests

[k6](https://k6.io) scripts for Waypoint. **Numbers in this file were measured on one developer
laptop with everything (k6, the app, Postgres, Redis) on the same machine. They show how the
changes behave relative to each other. They are not production capacity numbers.**

| Script | What it does |
|---|---|
| `redirect.js` | Redirect-heavy: every request follows an existing link (HTTP 307, not followed). |
| `mixed.js` | 85% follow a link, 10% create a link, 5% follow a code that does not exist (404). |

Each run is a 10 s warm-up (10 VUs, excluded from the thresholds) followed by a 30 s measured phase
(50 VUs by default). `LINKS` controls how many links are created first; `LINKS=1` sends every
request to the same link (a "hot link").

## Running them

Rate limits are per client, and a single load generator is one client, so lift them with the overlay
(it also quiets request logging):

```bash
cd waypoint
export HASH_ID_SALT=any-local-salt
docker compose -f docker-compose.yml -f loadtest/docker-compose.loadtest.yml up -d --build app postgres redis

# k6 inside the compose network (no local install needed)
docker run --rm --network waypoint_default -v "$PWD/loadtest:/scripts" grafana/k6 run \
  -e BASE_URL=http://app:8080 -e VUS=50 -e DURATION=30s \
  --summary-export /scripts/results/my-run.json /scripts/redirect.js
```

Compare click-counting strategies on identical code with `CLICKS_BUFFERED=false` (one synchronous
`UPDATE` per redirect) versus the default `true` (Redis buffer, flushed every 5 s). The compose
network is named after the compose project (`<project>_default`; use `-p` to change it). If ports
5432/6379/8080 are taken on your machine, set `POSTGRES_HOST_PORT`, `REDIS_HOST_PORT` and
`APP_HOST_PORT`.

## Chaos experiments

`chaos.js` and `chaos/run_chaos.py` break Redis or Postgres under steady load and measure what happens. Method, results and the three defects they found:
[`docs/CHAOS.md`](../../docs/CHAOS.md).

## Results (2026-12-01)

Raw k6 output (`*.txt`, `*.json`) and the machine description are in [`results/`](results/).
Latency is client-observed, measured phase only. `req/s` is k6's rate over the whole run,
including the warm-up.

| Run | Links | Click counting | req/s | avg ms | median ms | p95 ms | max ms | Failed |
|---|---:|---|---:|---:|---:|---:|---:|---:|
| `redirect-buffered` (first run after startup) | 200 | buffered | 3,720 | 14.3 | 10.0 | 41.3 | 161 | 0% |
| `redirect-buffered-rerun` | 200 | buffered | 4,580 | 13.1 | 9.1 | 38.6 | 172 | 0% |
| `redirect-unbuffered` | 200 | direct UPDATE | 4,235 | 10.3 | 9.0 | 20.7 | 133 | 0% |
| `redirect-unbuffered-hotlink` | 1 | direct UPDATE | **1,135** | 43.0 | 40.9 | 58.8 | 138 | 0% |
| `redirect-buffered-hotlink` | 1 | buffered | **5,119** | 13.4 | 9.1 | 39.6 | 214 | 0% |
| `mixed-buffered` (redirect / create) | 200 | buffered | 4,769 | 13.3 / 2.6 | 9.3 / 2.4 | 38.8 / 3.7 | 168 / 35 | 0% |

### What this does and does not show

- **Hot links: buffering helps a lot.** When every request hits the same link, the synchronous
  `UPDATE ... count = count + 1` serializes on one row lock: 1,135 req/s unbuffered versus 5,119 req/s
  buffered (about 4.5x), and the median latency drops from 41 ms to 9 ms. This is the case the
  Redis buffer exists for.
- **Spread-out traffic: buffering did not help in this setup.** With 200 links there is almost no row
  contention, and the unbuffered run had a *better* p95 (20.7 ms vs 39-41 ms) with similar
  throughput. I did not investigate why the buffered tail is higher here; plausible causes
  (single hot Redis hash key, the periodic flush) are untested hypotheses. If your traffic is evenly
  spread, set `CLICKS_BUFFERED=false`.
- **Noise is large.** The two identical buffered runs differ by about 23% in throughput. Every other
  row is a single run, so differences smaller than roughly 25% should not be read as real. The
  first run after a restart is also colder (JIT, connection pools) than later ones.
- **Counts stayed exact.** After the buffered hot-link run (204,826 requests, 5 s flushes running
  throughout), the link's click count was 204,825, exactly the number of redirects served, and no
  `clicks:*` keys were left in Redis.
- **Not measured:** anything over a real network, TLS, more than one app instance, Postgres tuning,
  or sustained runs longer than 30 s. Other containers were also running on the test machine.
