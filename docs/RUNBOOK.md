# Runbook

One section per alert in [`waypoint/infra/prometheus/rules/slo.yml`](../waypoint/infra/prometheus/rules/slo.yml). Background: [SLO.md](SLO.md), and what
happens when each dependency fails (measured): [CHAOS.md](CHAOS.md).

Handy first commands (from `waypoint/`, adjust the compose file for production):

```bash
docker compose ps                                     # is everything up and healthy?
docker compose logs --since 10m app | grep -E '"level":"(WARN|ERROR)"' | tail -50
curl -s localhost:8080/actuator/health/readiness      # UP/DOWN (database)
curl -s localhost:8080/actuator/prometheus | grep -E 'waypoint_(cache|clicks|ratelimit|redis)'
docker exec <redis> redis-cli ping ; docker exec <postgres> pg_isready
```
In Grafana, "Waypoint overview" shows latency, errors, cache and fallback activity. In Jaeger, search service `waypoint` for slow or failing traces.

## WaypointAvailabilityBudgetBurnFast
**Means:** more than about 1.4% of redirects are failing with a server error, enough to spend 2% of the monthly budget in an hour. **Severity:** page.
1. Which dependency? Check `WaypointRedisDegraded` and the readiness probe. Postgres down shows as readiness DOWN and `outcome="error"` for codes that are not cached.
2. Look at errors in the app log and a failing trace in Jaeger (`error=true`).
3. If a deploy just happened, roll it back first and investigate afterwards.
4. Postgres down: restore it. Cached links keep working; unknown or uncached codes return 500 until it is back (this is counted against the SLO).

## WaypointAvailabilityBudgetBurnSlow
**Means:** a smaller but sustained error rate (about 0.6% over 6 h). **Severity:** page. Same investigation as above; look for one failing code path (one endpoint, one kind of link) rather than an outage.

## WaypointAvailabilityBudgetBurnTicket
**Means:** errors exceed the budget's earning rate over 3 days. **Severity:** ticket, no page. Find and fix the recurring cause during working hours. A single short outage can raise this one.

## WaypointLatencyBudgetBurnFast
**Means:** more than about 14% of successful redirects take longer than 100 ms (server side). **Severity:** page.
1. CPU or GC? Check `process_cpu_usage` and heap on the dashboard; the app container may be throttled by its CPU limit.
2. Database slow? `hikaricp_connections_pending`, `WaypointDbPoolSaturated`. Look at the `resolve link` spans: `source=database` ones that are slow point at Postgres.
3. Cache cold or bypassed? A falling hit ratio, or `waypoint_cache_lookups_total{result="bypassed"}` rising, means Redis is being skipped (see `WaypointRedisDegraded`).
4. Just restarted? A cold JVM is slow for the first minutes; it should clear.

## WaypointLatencyBudgetBurnSlow
**Means:** latency has been above target for hours. **Severity:** ticket. Same checks; look for slow growth (data volume, a leak, a missing index).

## WaypointDown
**Means:** Prometheus cannot scrape the app for a minute. **Severity:** page.
- Container not running: `docker compose ps`, then logs (`docker compose logs app`).
- Running but not answering: the app is frozen. Take a thread dump (`docker exec <app> kill -3 1`, then read the container log). If many `http-nio` threads wait on Redis or on a database connection, that is the failure class [CHAOS.md](CHAOS.md) describes; the timeouts and circuit breaker should prevent it, so treat it as a bug.
- Prometheus itself broken or network problem between them: check `up{job="prometheus"}`.

## WaypointRedisDegraded
**Means:** calls to Redis are failing; the circuit breaker is skipping Redis and redirects are served from Postgres. **Severity:** warning. Users are mostly unaffected, but: rate limits are per instance, clicks are written straight to Postgres, and database load rises.
1. `redis-cli ping`; is the container up, out of memory, or frozen?
2. Restart it if needed. The app resumes using Redis by itself within about 5 s of it answering (the breaker's probe).
3. Clicks that were buffered in Redis and not yet flushed are lost if Redis died without persistence (measured: about 2% of one run). Production Redis uses AOF every second, so expect about a second's worth.

## WaypointClickFallbackActive
**Means:** clicks are being written directly to Postgres because the Redis buffer is unavailable. **Severity:** warning. Usually a symptom of `WaypointRedisDegraded`. Watch Postgres write load (`hikaricp_connections_active`); on a very hot link the direct writes serialize on one row.

## WaypointClickFlushFailing
**Means:** at least 3 flushes failed in 5 minutes; clicks are accumulating in Redis. **Severity:** warning.
- Usually Postgres is unreachable or slow. Check readiness and `pg_isready`. Nothing is lost: the batch is only deleted after the database commit, and a crashed batch is picked up next time.
- Check `redis-cli hlen clicks:pending` and `redis-cli keys 'clicks:flushing:*'`; leftover `flushing` keys are batches waiting for the next successful flush.
- Redis `maxmemory-policy` must be `volatile-lru`, otherwise memory pressure could evict the buffer.

## WaypointRateLimitBackendErrors
**Means:** the Redis-backed rate limiter is failing and each instance is limiting on its own. **Severity:** warning. Normally accompanies `WaypointRedisDegraded`. If it appears alone, the limiter's bulkhead may be shedding (`waypoint_ratelimit_shed_total`): a single client is hammering the service. Check who (access logs) and decide whether to block them.

## WaypointDbPoolSaturated
**Means:** requests are waiting for a database connection (pool of 10). **Severity:** warning. Slow queries, a Postgres problem, or too much traffic reaching the database (cache bypassed, many cache misses from probing). After a connection wait of 2 s requests fail with 500 by design. Look at `resolve link` spans, `pg_stat_activity`, and the cache hit ratio.

## WaypointHeapNearlyFull
**Means:** JVM heap above 90% for 10 minutes. **Severity:** warning. Check for a leak (heap that never drops after GC), then raise the container memory limit (`MaxRAMPercentage` is 75% of it) or restart as a stopgap.
