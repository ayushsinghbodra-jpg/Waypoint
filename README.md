# Waypoint

A URL shortener built to be operated, not just to work: Spring Boot, PostgreSQL, Redis, with
health probes, Prometheus metrics, a Grafana dashboard, load tests, and a hardened container stack.

Every claim below is backed by a test or a command that was actually run; where something was *not*
verified, this file says so (see [Known limitations](#known-limitations)).

## What it does

- Shorten a URL (`POST /api/shorturl`) and follow it (`GET /r/{code}` -> `307`).
- Custom aliases, link expiry, one-time links (the single use is claimed atomically in Postgres).
- QR code for any link (`GET /api/shorturl/{code}/qr.png`), click statistics, OpenAPI spec + Swagger UI at `/swagger-ui.html`.
- Owners with API keys; only the owner can delete a link.
- Per-client rate limits shared across replicas through Redis.
- Expired or used-up links answer `410`, unknown codes `404`, infrastructure failures `5xx` (never "not found").

## Architecture

```mermaid
flowchart LR
    client([Browser / API client]) --> caddy["Caddy<br/>TLS, sets X-Forwarded-For"]
    caddy --> app["Waypoint<br/>Spring Boot"]
    app -- "links, owners" --> pg[("PostgreSQL")]
    app -- "link cache, click buffer,<br/>rate-limit buckets" --> redis[("Redis")]
    prom["Prometheus"] -- "scrape /actuator/prometheus<br/>(private network only)" --> app
    graf["Grafana"] --> prom
```

The hot path, a redirect:

```mermaid
sequenceDiagram
    participant C as Client
    participant A as Waypoint
    participant R as Redis
    participant P as PostgreSQL
    C->>A: GET /r/{code}
    A->>R: rate-limit bucket (Bucket4j)
    A->>R: GET link:{code}
    alt cache hit
        R-->>A: id, url, expiry
    else miss
        A->>P: SELECT ... WHERE code = ?
        P-->>A: link
        A->>R: SET link:{code} (24h +/-10%, never past expiry)
    end
    A->>R: HINCRBY clicks:pending
    A-->>C: 307 Location
    Note over A,P: every 5s a flush adds the batch to Postgres
```

## Run it

Requirements: Docker with Compose, and for development JDK 25.

**Development stack** (app, Postgres, Redis, Prometheus, Grafana):

```bash
cd waypoint
export HASH_ID_SALT=$(openssl rand -hex 16)
docker compose up -d --build
# app: http://localhost:8080   Swagger UI: http://localhost:8080/swagger-ui.html
# Prometheus: http://localhost:9090   Grafana: http://localhost:3000 (admin/admin; dashboard "Waypoint overview")
```

Host ports are overridable (`APP_HOST_PORT`, `POSTGRES_HOST_PORT`, `REDIS_HOST_PORT`, `PROMETHEUS_HOST_PORT`, `GRAFANA_HOST_PORT`).

**Production-style stack** (Caddy in front, nothing else published, secrets as files):

```bash
cd waypoint
./infra/docker/generate-secrets.sh
BASE_URL=https://short.example.com/ SITE_ADDRESS=short.example.com \
  docker compose -f infra/docker/docker-compose.prod.yml up -d --build --wait
```

Without a domain use `SITE_ADDRESS=:80` and `BASE_URL=http://localhost/`. Prometheus and Grafana are bound to `127.0.0.1` only.

**Without Docker:** start Postgres and Redis yourself, set `HASH_ID_SALT`, run `./gradlew bootRun` in `waypoint/`.

## Try the API

```bash
curl -s -X POST localhost:8080/api/shorturl -H 'Content-Type: application/json' \
     -d '{"url":"https://example.com/some/long/path","alias":"demo","expiresAt":"2031-01-01T00:00:00Z"}'
curl -i localhost:8080/r/demo                      # 307 -> https://example.com/some/long/path
curl -s localhost:8080/api/shorturl/demo/stats
curl -s localhost:8080/api/shorturl/demo/qr.png -o demo.png

# ownership: register once (the key is shown once), then create and delete with it
KEY=$(curl -s -X POST localhost:8080/api/owners -H 'Content-Type: application/json' -d '{"name":"me"}' | python3 -c 'import sys,json;print(json.load(sys.stdin)["response"]["apiKey"])')
curl -s -X POST localhost:8080/api/shorturl -H "X-API-Key: $KEY" -H 'Content-Type: application/json' -d '{"url":"https://example.com","alias":"mine"}'
curl -i -X DELETE localhost:8080/api/shorturl/mine -H "X-API-Key: $KEY"    # 204
```

| Request | Notes |
|---|---|
| `POST /api/shorturl` | `url` required. Optional: `alias` (3-32 of `A-Za-z0-9_-`, reserved words refused), `expiresAt` (ISO-8601, future), `oneTime`. `X-API-Key` optional (ownership). `201`; `409` alias taken; `400` invalid/forbidden target; `401` bad key. Every call makes a new code, even for a repeated URL. |
| `GET /r/{code}` | `307`; `404` unknown; `410` expired or used. |
| `GET /api/shorturl/{code}/stats` | Click count includes clicks still buffered in Redis. |
| `GET /api/shorturl/{code}/qr.png?size=256` | PNG, size clamped to 64-1024. |
| `DELETE /api/shorturl/{code}` | `X-API-Key` of the owner. `204`; `401` no/invalid key; `403` not yours (anonymous links cannot be deleted); `404`. |
| `POST /api/owners` | `{"name": "..."}` -> API key, shown once, stored only as a SHA-256 hash. |

## Configuration

All settings are environment variables with safe defaults (see `waypoint/src/main/resources/application.yaml`).

| Variable | Default | Meaning |
|---|---|---|
| `HASH_ID_SALT` | **required** | Salt for generated codes. Not a secret-strength key, see design notes. |
| `BASE_URL` | `http://localhost:8080/` | Public address used in returned short URLs; links pointing at this host are refused. |
| `DB_URL` / `DB_USERNAME` / `DB_PASSWORD` | local Postgres | Database. In the production stack the password is a mounted secret file. |
| `REDIS_HOST` / `REDIS_PORT` | `localhost` / `6379` | Redis. |
| `API_RATE_LIMIT_CAPACITY` / `_WINDOW` | `10` / `1m` | Per client on `/api/shorturl/*` and `/api/owners/*`. |
| `REDIRECT_RATE_LIMIT_CAPACITY` / `_WINDOW` | `120` / `1m` | Per client on `/r/*`. |
| `RATE_LIMIT_DISTRIBUTED` | `true` | Keep rate-limit counters in Redis (falls back to local if Redis is down). |
| `FORWARD_HEADERS_STRATEGY` | `none` | Set `native` behind a reverse proxy, and list it in `TRUSTED_PROXIES` (regex). Otherwise `X-Forwarded-For` is ignored. |
| `CLICKS_BUFFERED` / `CLICKS_FLUSH_INTERVAL` | `true` / `PT5S` | Buffer clicks in Redis and flush in batches; `false` = one `UPDATE` per redirect. |
| `CACHE_TTL` / `CACHE_NEGATIVE_TTL` | `24h` / `60s` | Cached links / remembered misses (+/-10% jitter). |
| `LOGGING_STRUCTURED_FORMAT_CONSOLE` | unset | `ecs` for one JSON object per log line, with `requestId`. |

## Test it

```bash
cd waypoint
./gradlew build        # needs Docker: integration tests start real Postgres and Redis with Testcontainers
```

168 tests: unit tests, MockMvc and real-Tomcat integration tests, concurrency tests (parallel creates,
a contested alias, a contested one-time link, concurrent flushers), a migration test that upgrades a database
holding legacy rows, and Redis-outage fallbacks. CI (`.github/workflows/ci.yml`) runs the build, then builds the image and smoke-tests the production
stack. Load tests: see [`waypoint/loadtest/`](waypoint/loadtest/README.md).

## Observability

- **Probes:** `/actuator/health/liveness` and `/actuator/health/readiness` (readiness = app + database; Redis is optional by design).
- **Metrics** at `/actuator/prometheus`: `waypoint_redirect_seconds` (histogram, tagged `outcome`), `waypoint_cache_lookups_total{result=hit|miss|negative_hit}`,
  `waypoint_ratelimit_rejected_total{limiter}`, `waypoint_shorten_requests_total`, `waypoint_clicks_flushed_total`, `waypoint_clicks_fallback_total`,
  `waypoint_cache_errors_total`, `waypoint_ratelimit_backend_errors_total`, plus the standard HTTP, JVM and HikariCP metrics.
- **Dashboard:** `waypoint/infra/grafana/dashboards/waypoint.json` (provisioned automatically): redirects/s, latency p50/p95/p99, 5xx rate,
  cache hit ratio, rate-limit rejections, shorten rate, JVM heap, DB connections.
- **Logs:** JSON with a `requestId` field; the id is also returned as `X-Request-Id`. A client-supplied id is reused only if it is short and plain.
- Operational endpoints are not reachable through the public reverse proxy (Caddy answers `404`).

## Design decisions

- **Codes are stored, not derived.** The `code` column is the source of truth (unique, indexed). Default codes are still Hashids of the id, so
  links created before the redesign keep working; a Java Flyway migration backfilled them and a test proves the old codes are unchanged. This also
  makes aliases possible and means the salt is no longer needed to resolve a link.
- **Hashids are obfuscation, not security.** Consecutive ids produce unrelated-looking codes, but anyone who learns the salt can enumerate every
  link, the salt is believed to be recoverable from a few known code/id pairs (documented weakness; not tested here), and anyone can watch ids grow
  to estimate volume. Treat all links as public. If links must be unguessable, switch to random codes: the code column makes that a small change.
- **One URL, many codes.** The unique constraint on `url` is gone. Repeated shortening makes a new code, which removes a find-then-insert race
  and allows per-campaign links, aliases and per-link expiry.
- **Atomic one-time links.** `UPDATE ... SET consumed_at = now() WHERE id = ? AND consumed_at IS NULL` decides who gets the single use; one-time links are never cached.
- **Cache entries never outlive the link** (TTL = min(24h +/-10%, time to expiry)); a remembered miss is evicted when a link is created with that code.
- **Click counting is buffered, and exact.** Clicks go to a Redis hash; a flush under a Redis lock adds them to Postgres in one transaction and deletes the batch
  only after commit, recovering batches left by a crash. The trade-off is at-least-once delivery (a crash between commit and delete would count one batch twice).
  In the load test the count matched the number of redirects exactly. It is **not always faster**, see the load-test README: it wins decisively for a hot link
  (about 4.5x throughput) and did not win for evenly spread traffic.
- **Redis is an optimisation, not a dependency.** If it is down, lookups go to Postgres, clicks are written directly, and rate limiting falls back to in-process buckets
  (and Redis is retried every 10 s). The cost: while Redis is down, limits are per instance again.
- **Forwarded headers are trusted only from the proxy.** The rate limiter keys on the connection address; Tomcat's RemoteIpValve may replace it from
  `X-Forwarded-For` only when the request comes from a configured proxy address. Verified through Caddy: forged headers did not create new buckets.
- **Target URL policy.** `http`/`https` only; no loopback, private, link-local, CGNAT or reserved IP literals (including `2130706433`, `0x7f.0.0.1`, IPv4-mapped IPv6);
  no `localhost`, `*.local`, `*.internal`; nothing pointing back at this service. Hostnames are **not** resolved (slow, defeated by DNS rebinding), so a public name
  that resolves to a private address is not caught; Waypoint never fetches targets itself.
- **Schema validated, not generated.** Flyway owns the schema and Hibernate runs with `ddl-auto: validate`: it caught a real column-type mismatch during development.

## Known limitations

- **CI has never run on GitHub.** The workflow is valid YAML and every command in it was run locally, but a run needs a push, which is up to you.
- **Not tested with several real instances.** Cross-replica behaviour (shared rate-limit buckets, the flush lock) is tested with two simulated replicas in one JVM against one Redis, not with two containers.
- **Single-node Postgres and Redis,** no HA, no backups configured. Losing Redis loses at most the unflushed clicks (a few seconds), cached links are rebuilt on demand.
- **Owner registration is open** (`POST /api/owners`): anyone can create an owner, limited only by the per-IP rate limit. There are no accounts, passwords or key rotation.
- **At-least-once click counting** (see above). Clicks for a link deleted before a flush are dropped.
- **Negative caching** lets a client fill Redis with up to (rate limit) x 60 s of miss markers per IP; bounded by the limit and the TTL, and the production Redis evicts TTL'd keys under memory pressure.
- **The web page** (`/`) only creates plain links; aliases, expiry, one-time links and QR codes are API-only.
- **Java 25 (LTS)** is used; the project originally targeted Java 26.
- **TLS** is handled by Caddy's automatic certificates; that path (public domain, ACME) was not exercised here.
- Per-click event streaming and an analytics dashboard were not built.
