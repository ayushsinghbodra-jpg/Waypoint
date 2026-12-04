# Service level objectives

What "working" means for Waypoint, how it is measured, and when someone gets woken up.
Rules: [`waypoint/infra/prometheus/rules/slo.yml`](../waypoint/infra/prometheus/rules/slo.yml).
Rule tests: [`waypoint/infra/prometheus/tests/slo_test.yml`](../waypoint/infra/prometheus/tests/slo_test.yml).
What to do when an alert fires: [`RUNBOOK.md`](RUNBOOK.md).

## The two SLOs

Both cover **following a short link** (`GET /r/{code}`), because that is the thing users and the
links' recipients actually depend on. Creating links is not covered (see "Not covered").

| # | SLI (what is measured) | Objective | Window | Error budget |
|---|---|---|---|---|
| 1 | **Availability:** redirects that did *not* end in a server error / all redirects. | 99.9% | 30 days | 0.1% of redirects, about 43 minutes of total outage per 30 days at constant traffic |
| 2 | **Latency:** successful (`found`) redirects answered within **100 ms** / all successful redirects. | 99% | 30 days | 1% of redirects may be slower |

Definitions that are easy to get wrong:

- **404 and 410 are "good".** An unknown code or an expired link is the correct answer, not a failure. Only `outcome="error"` (an exception that
  became a 5xx) counts against availability.
- **429 is "good" and not counted.** Rate-limited requests are rejected by the filter before the redirect handler runs; they are the client's doing.
- **Latency is measured inside the service** (`waypoint_redirect_seconds`, from entering the handler to having the response decided), not at the client.
  It excludes network time, the reverse proxy and the servlet container's queueing. Use the load-test numbers for client-observed latency.
- The 100 ms boundary is an exact histogram bucket (`le="0.1"`), configured in code, so the SLI is not an interpolation.

## How alerts relate to the budget

Alerts fire on **burn rate**, not on raw error counts: burn rate = observed bad ratio / allowed bad ratio.
A burn rate of 1 spends exactly the whole budget by the end of the window. Each alert requires a long window and a short window
to both be over the threshold (multi-window, multi-burn-rate, as in the Google SRE Workbook): the long window shows the problem is
big enough to matter, the short one shows it is still happening, so alerts clear quickly after a fix.

| Alert | Burn rate | Windows | Spends | Severity |
|---|---|---|---|---|
| `WaypointAvailabilityBudgetBurnFast` | 14.4x | 1 h and 5 min | 2% of the 30-day budget in 1 h | page |
| `WaypointAvailabilityBudgetBurnSlow` | 6x | 6 h and 30 min | 5% in 6 h | page |
| `WaypointAvailabilityBudgetBurnTicket` | 1x | 3 d and 6 h | budget used as fast as it is earned | ticket |
| `WaypointLatencyBudgetBurnFast` | 14.4x | 1 h and 5 min | | page |
| `WaypointLatencyBudgetBurnSlow` | 6x | 6 h and 30 min | | ticket |

All SLO alerts are suppressed below 0.05 redirects/s (about 180 per hour): with almost no traffic a single failed request is 100% errors,
and paging on that would be noise.

Cause alerts (they tell you *why*, and fire before users are hurt): `WaypointDown`, `WaypointRedisDegraded`, `WaypointClickFallbackActive`,
`WaypointClickFlushFailing`, `WaypointRateLimitBackendErrors`, `WaypointDbPoolSaturated`, `WaypointHeapNearlyFull`.

## Verified how

`promtool test rules` replays synthetic traffic through the rules and checks, among others: healthy traffic raises nothing; 10% errors pages
via the fast alert; a 0.8% error rate is a slow burn only; a 3-minute blip does not page but does file a ticket; an almost idle service never pages;
30% slow redirects pages via the latency alert. Run it with the command in the header of the test file.
These tests prove the rules do what this document says. They do **not** prove the thresholds are right for your traffic.

## Not covered, on purpose

- **Creating links** (`POST /api/shorturl`): low volume, and a failure is visible to the person doing it. Add an SLO if it becomes a product promise.
- **Dashboards or the Swagger UI.**
- **End-to-end availability as a user sees it** (DNS, TLS, the proxy): needs an external probe, for example a blackbox exporter checking a real short link
  from outside the host.
- **Alert delivery.** Prometheus evaluates the alerts; routing them to a pager or chat needs Alertmanager and credentials that belong to you (see `docs/TODO-HUMAN.md`).
- **The SLO window is 30 days but Prometheus here keeps 7 to 15 days.** The 3-day alert works; a true 30-day compliance report needs longer retention
  or a remote store.
