# Chaos experiments

Waypoint's design claims that Redis and Postgres failures degrade the service instead of killing it.
These experiments test that claim by breaking the dependencies under load. **The claim was false for the
code as first written.** The experiments found three separate defects, each of which is now fixed and has a regression test.

Runner: [`waypoint/loadtest/chaos/run_chaos.py`](../waypoint/loadtest/chaos/run_chaos.py) (standard library only) with the k6 script
[`chaos.js`](../waypoint/loadtest/chaos.js). Raw data for every run (k6 summary, Prometheus time series, alert timeline, thread dump) is in
[`waypoint/loadtest/results/chaos-*`](../waypoint/loadtest/results/).

## Method

- **Load:** 800 requests/s of `GET /r/{code}` against 200 already-cached links, as an *open* workload (requests keep arriving at a fixed rate whether or not earlier
  ones finished, like real users; a fixed set of virtual users would slow itself down and hide the damage). Each request has a 5 s timeout, so a hung request is a failure.
- **Timeline:** 30 s healthy, 30 s with the fault, 40 s after repair. Per-phase numbers use the request's wall-clock time.
- **Faults:** `docker kill` (the process dies, connections are refused at once), `docker pause` (the process freezes: connections are accepted but never
  answered, like a hung server or network partition).
- **Validity check:** if more than 1% of requests fail in the *healthy* phase the run is marked invalid. This mattered: see experiment 1.
- **Measured:** client-side failures and latency per phase, server-side Prometheus metrics, the readiness probe, which alerts fired and when,
  and **click accounting** (clicks stored vs redirects served).
- **Caveats:** one machine hosts everything, including the load generator and other containers; every row is a single run (n=1), so differences of a few
  tens of percent in latency are noise; 800 req/s is a modest rate; the hardware and the stack are not production.

## Results

| # | Experiment | Failed requests: before / during / after the fault | p95 latency during the fault | Readiness probe failed | Clicks |
|---|---|---|---|---|---|
| 1a | Redis **killed**, original code | 0% / **98.7%** / 3.8% | **5,000 ms** (client timeout) | 15 of 47 samples | not comparable (see below) |
| 1b | Redis **killed**, all fixes | 0% / **0%** / 0% | 208 ms (max 1.4 s) | **0 of 61** | **1,849 of 79,499 lost (2.3%)** |
| 2 | Redis **frozen**, all fixes | 0% / **0%** / 0% | 7.4 ms | 0 of 64 | **exact** (difference 0) |
| 3 | Postgres killed, cached links only | 0% / 0% / 0% | 2.7 ms | 9 of 54 (by design) | **exact** |
| 4a | Postgres killed + 10% probing traffic, 30 s connection wait (old default) | 0.3% / **94.7%** of cached-link requests / 11.8% | **20,326 ms** | 5 of 24 | inflated (see below) |
| 4b | same, 2 s connection wait (new default) | 0% / **0%** of cached-link requests / 0% | 8.3 ms (cached links) | 8 of 54 | **exact** |

Experiment 4b: the probing requests (unknown codes, 10% of traffic) *do* fail during the outage, within about 2 s, because answering them needs Postgres.
That is the correct behaviour. What changed is that they no longer take everyone else down with them.

### Reading the click column
- **1b loses clicks, and that is a real cost.** SIGKILLing a Redis that has no persistence throws away everything in memory, including the clicks buffered since
  the last 5-second flush: 1,849 clicks, about 2.3% of the run. The production compose file runs Redis with AOF (`appendfsync everysec`), which should bound the loss to
  about one second of clicks; that configuration was **not** tested here.
- **2 and 3 are exact** because a frozen Redis keeps its memory, and a dead Postgres just delays the flush.
- 1a and 4a count *more* clicks in the database than the client saw succeed: the server finished redirects the client had already given up on.

## What the experiments found

### Defect 1: a hung Redis froze the whole application (experiment 1a)
With Spring Data Redis's defaults, commands to a dead Redis do not fail, they wait (Lettuce queues commands while reconnecting and waits up to a minute for answers).
Every request touched Redis, request threads piled up, Tomcat ran out of threads, and **even `/actuator/health` and `/actuator/prometheus` stopped answering**:
Prometheus has no data for about 35 s. The `cache errors` counter stayed at zero for the whole outage, because nothing threw: the "degrade to the database" code never ran.
The README's earlier claim that Redis is "an optimisation, not a dependency" was only true for a Redis that refused connections quickly.

**Fix:** a 250 ms command timeout and 500 ms connect timeout; `disconnectedBehavior=REJECT_COMMANDS` so commands fail instantly while disconnected
(`RedisClientConfig`); and a circuit breaker (`RedisAvailability`) so that after one failure requests skip Redis entirely for 5 s, then a single probe decides whether to
resume. Regression tests: `RedisBlackHoleIntegrationTest` (a socket that accepts and never answers: first lookup waits one timeout, the next 1,000 take under 500 ms),
`RedisAvailabilityTest`.

### Defect 2: the distributed rate limiter collapsed under one busy client (invalid runs of experiment 1)
Two early attempts were **invalid**: the service was already failing in the *healthy* phase. The runner captured a thread dump the moment readiness failed:
162 of about 200 request threads were blocked inside Bucket4j's Redis implementation (`compareAndSwap` and `getStateData` waiting on futures).
That implementation is a compare-and-swap loop. A load generator is a single client, so all requests fight over one bucket key; conflicts force retries,
latency rises, more threads pile in, and it never recovers (a metastable failure). A cold JIT is enough to start it. Killing Redis "cured" it only because the limiter then
fell back to local buckets, which is why this hid behind defect 1.

**Fix:** a bulkhead (at most 16 threads in the Redis limiter at once; the rest use the local limiter immediately), a 300 ms request timeout, and the existing 10 s retry gate
(`DistributedBuckets`). Regression test: 200 threads hammering one bucket must finish 20,000 checks in under 30 s
(`DistributedRateLimitIntegrationTest.manyThreadsHammeringOneBucketNeverStallTheCallers`).
Evidence it works: the cold-start collapse happened in 2 of 2 early cold starts and in none of the runs after the fix (one cold start measured; treat that as encouraging, not proven).

### Defect 3: a database outage froze the application through the connection wait (experiment 4a)
HikariCP waits 30 s for a connection by default. During a Postgres outage every cache-missing request (bots probing random codes) held a thread for 30 s, the threads ran out, and
requests for **cached** links, which need no database at all, failed too: 94.7% failed, p95 20 s, and the load generator could not even send 39,794 requests.

**Fix:** `spring.datasource.hikari.connection-timeout` is now 2 s (`DB_CONNECTION_TIMEOUT`). The same experiment then shows 0% failures for cached links.

### Smaller findings
- Startup: with the 250 ms timeout, the very first Redis connection of a cold JVM could time out (a flaky test exposed it). The connection is now opened eagerly, with retries, before the app reports ready.
- Alerts: with fast failures the `WaypointRedisDegraded` alert went pending about 12 s after the fault and fired about 43 s after it (scrape interval, a 1-minute rate window, and the alert's own 30 s `for`).
  Detection took far longer than the damage did; for a real paging alert that delay would need tuning.
- Latency spikes remain at the instant of failure and of recovery (max 1.4 s and 2.1 s in 1b), and 702 requests were not sent in 1b.
  The cost of the first timed-out calls and of re-establishing connections was not driven down further.

## Not covered
Network latency and packet loss, slow (not dead) dependencies, disk-full, a restart of the app under load, several app instances, killing Redis and Postgres together,
longer outages than 30 s, and higher request rates.

## Reproduce
```bash
cd waypoint
export HASH_ID_SALT=any APP_HOST_PORT=18080 POSTGRES_HOST_PORT=15432 REDIS_HOST_PORT=16379   # adjust if those ports are taken
docker compose -f docker-compose.yml -f loadtest/docker-compose.loadtest.yml -p wpchaos up -d --build
python3 loadtest/chaos/run_chaos.py --label redis-kill  --target redis    --mode kill
python3 loadtest/chaos/run_chaos.py --label redis-pause --target redis    --mode pause
python3 loadtest/chaos/run_chaos.py --label pg-probes   --target postgres --mode kill --miss-ratio 0.1
# old Postgres behaviour for comparison: DB_CONNECTION_TIMEOUT=30000 docker compose ... up -d app
```
