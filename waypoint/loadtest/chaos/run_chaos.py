#!/usr/bin/env python3
"""Fault-injection experiment: steady redirect load while a dependency is broken, then repaired.

    python3 loadtest/chaos/run_chaos.py --label redis-kill --target redis --mode kill

Needs the dev stack with the load-test overlay already running (see loadtest/README.md):
    docker compose -f docker-compose.yml -f loadtest/docker-compose.loadtest.yml -p wpchaos up -d --build

Modes:  kill   SIGKILL the container (connections are refused immediately)
        pause  freeze the container (connections hang: no answer, no refusal; a network partition or a hung server)
Targets: redis | postgres

Writes loadtest/results/chaos-<label>.json (everything measured) and prints a summary.
Standard library only.
"""
import argparse, json, subprocess, sys, time, urllib.parse, urllib.request

ROOT = __import__("pathlib").Path(__file__).resolve().parents[1]          # .../loadtest
CONTAINERS = {"redis": "waypoint-redis", "postgres": "waypoint-postgres"}


def sh(*cmd, check=True):
    return subprocess.run(cmd, capture_output=True, text=True, check=check)


def http_json(url, timeout=3):
    try:
        with urllib.request.urlopen(url, timeout=timeout) as r:
            return json.load(r)
    except Exception as e:                      # the app may legitimately be unreachable during an experiment
        return {"_error": str(e)}


def status_of(url, timeout=3):
    try:
        with urllib.request.urlopen(url, timeout=timeout) as r:
            return r.status
    except urllib.error.HTTPError as e:
        return e.code
    except Exception:
        return None


def sleep_until(ms):
    while (d := ms / 1000 - time.time()) > 0:
        time.sleep(min(d, 0.5))


def prom_range(prom, query, start, end, step=5):
    qs = urllib.parse.urlencode({"query": query, "start": start, "end": end, "step": step})
    data = http_json(f"{prom}/api/v1/query_range?{qs}", timeout=10)
    out = {}
    for s in data.get("data", {}).get("result", []):
        key = ",".join(f"{k}={v}" for k, v in sorted(s["metric"].items()) if k not in ("__name__", "application", "job", "instance")) or "all"
        out[key] = [[float(t), float(v) if v not in ("NaN", "+Inf", "-Inf") else None] for t, v in s["values"]]
    return out


QUERIES = {
    "redirects_per_s_by_outcome": 'sum by (outcome) (rate(waypoint_redirect_seconds_count[15s]))',
    "redirect_p95_s": 'histogram_quantile(0.95, sum by (le) (rate(waypoint_redirect_seconds_bucket[15s])))',
    "http_5xx_per_s": 'sum(rate(http_server_requests_seconds_count{status=~"5.."}[15s]))',
    "cache_errors_per_s": 'rate(waypoint_cache_errors_total[15s])',
    "click_fallbacks_per_s": 'rate(waypoint_clicks_fallback_total[15s])',
    "ratelimit_backend_errors_per_s": 'sum(rate(waypoint_ratelimit_backend_errors_total[15s]))',
    "flush_failures_per_s": 'rate(waypoint_clicks_flush_failures_total[15s])',
    "db_connections_active": 'sum(hikaricp_connections_active)',
    "db_connections_pending": 'sum(hikaricp_connections_pending)',
    "error_ratio_5m": 'waypoint:redirect_error_ratio:rate5m',
}


def main():
    a = argparse.ArgumentParser()
    a.add_argument("--label", required=True)
    a.add_argument("--target", choices=CONTAINERS, default="redis")
    a.add_argument("--mode", choices=("kill", "pause"), default="kill")
    a.add_argument("--rate", type=int, default=800)
    a.add_argument("--before", type=int, default=30, help="seconds of healthy load before the fault")
    a.add_argument("--outage", type=int, default=30, help="seconds the dependency is broken")
    a.add_argument("--after", type=int, default=40, help="seconds of load after repair")
    a.add_argument("--app", default="http://localhost:18080")
    a.add_argument("--prom", default="http://localhost:19090")
    a.add_argument("--network", default="wpchaos_default")
    a.add_argument("--k6-base", default="http://app:8080", help="app address as seen from inside the compose network")
    a.add_argument("--db-container", default="waypoint-postgres")
    a.add_argument("--app-container", default="waypoint-app")
    a.add_argument("--db-user", default="ayush")
    a.add_argument("--miss-ratio", type=float, default=0.0, help="share of requests for non-existent codes (each costs a database lookup)")
    a.add_argument("--note", default="")
    args = a.parse_args()

    container = CONTAINERS[args.target]
    run_id = f"{args.label}-{int(time.time())}"
    setup_margin = 12                                  # k6 container start + creating and warming the links
    launch = time.time()
    t_kill = launch + setup_margin + args.before
    t_restore = t_kill + args.outage
    duration = args.before + args.outage + args.after
    res = ROOT / "results"
    summary_name = f"chaos-{args.label}-k6.json"

    print(f"[{args.label}] {args.target}/{args.mode}: {args.before}s healthy, {args.outage}s outage, {args.after}s recovery at {args.rate} req/s")
    k6_log = open(res / f"chaos-{args.label}-k6.txt", "w")
    k6 = subprocess.Popen(
        ["docker", "run", "--rm", "--network", args.network, "-v", f"{ROOT}:/scripts", "grafana/k6", "run",
         "-e", f"BASE_URL={args.k6_base}", "-e", f"RATE={args.rate}", "-e", f"DURATION={duration}s", "-e", f"RUN_ID={run_id}", "-e", f"MISS_RATIO={args.miss_ratio}",
         "-e", f"T_KILL_MS={int(t_kill * 1000)}", "-e", f"T_RESTORE_MS={int(t_restore * 1000)}",
         "--summary-export", f"/scripts/results/{summary_name}", "/scripts/chaos.js"],
        stdout=k6_log, stderr=subprocess.STDOUT)

    events, alerts_seen, health = [], {}, []
    # docker's restart policy would otherwise quietly undo a kill
    sh("docker", "update", "--restart=no", container)

    dumped = []

    def observe():
        ts = time.time()
        code = status_of(f"{args.app}/actuator/health/readiness", timeout=2)
        health.append({"t": ts, "readiness_http": code})
        if code != 200 and not broken and not dumped:
            # the app is unhealthy BEFORE any fault: capture evidence (SIGQUIT makes the JVM print all thread stacks to its log)
            dumped.append(ts)
            sh("docker", "exec", args.app_container, "kill", "-3", "1", check=False)
            time.sleep(1.5)
            (res / f"chaos-{args.label}-threaddump.txt").write_text(sh("docker", "logs", "--since", "10s", args.app_container, check=False).stdout)
            print(f"  !! readiness failed at t+{ts - launch:.1f}s BEFORE the fault; thread dump saved")
        for al in http_json(f"{args.prom}/api/v1/alerts").get("data", {}).get("alerts", []):
            k = al["labels"].get("alertname")
            alerts_seen.setdefault(k, {"first_seen": None, "states": {}})
            alerts_seen[k]["states"].setdefault(al["state"], ts)

    broken = repaired = False
    end = launch + setup_margin + duration + 15
    while time.time() < end:
        now = time.time()
        if not broken and now >= t_kill:
            cmd = ("kill",) if args.mode == "kill" else ("pause",)
            sh("docker", *cmd, container)
            events.append({"t": time.time(), "event": f"{args.mode} {container}"})
            print(f"  t+{now - launch:5.1f}s  {args.mode} {container}")
            broken = True
        if broken and not repaired and now >= t_restore:
            sh("docker", "unpause" if args.mode == "pause" else "start", container)
            events.append({"t": time.time(), "event": f"restore {container}"})
            print(f"  t+{now - launch:5.1f}s  restored {container}")
            repaired = True
        observe()
        time.sleep(2)
    sh("docker", "update", "--restart=unless-stopped", container, check=False)
    k6.wait(timeout=120)
    k6_log.close()
    print("  load finished; letting the click buffer flush ...")
    time.sleep(12)

    series_end = time.time()
    metrics = {k: prom_range(args.prom, q, launch, series_end) for k, q in QUERIES.items()}

    k6s = json.load(open(res / summary_name))["metrics"]
    def trend(name):
        m = k6s.get(f"http_req_duration{{phase:{name}}}", {})
        return {k: round(m[k], 1) for k in ("avg", "med", "p(90)", "p(95)", "max") if k in m}
    def hit_trend(name):
        m = k6s.get(f"http_req_duration{{phase:{name},kind:hit}}", {})
        return {k: round(m[k], 1) for k in ("med", "p(95)", "max") if k in m}
    def hit_failed(name):
        m = k6s.get(f"http_req_failed{{phase:{name},kind:hit}}", {})
        return m.get("passes"), m.get("fails")
    def failed(name):
        m = k6s.get(f"http_req_failed{{phase:{name}}}", {})
        return m.get("value"), m.get("passes"), m.get("fails")
    phases = {}
    for p in ("before", "outage", "after"):
        rate_failed, nfail, nok = failed(p)
        hf, hok = hit_failed(p)
        phases[p] = {"latency_ms": trend(p), "failed_ratio": rate_failed, "failed": nfail, "succeeded": nok,
                     "cached_link_requests": {"failed": hf, "succeeded": hok, "latency_ms": hit_trend(p)}}

    ok = int(k6s.get("redirects_ok", {}).get("count", 0))
    row = sh("docker", "exec", args.db_container, "psql", "-U", args.db_user, "-d", "waypoint", "-tAc",
             f"SELECT coalesce(sum(count),0) FROM short_url WHERE url LIKE 'https://example.com/chaos/{run_id}/%'", check=False).stdout.strip()
    pending = sh("docker", "exec", "waypoint-redis", "redis-cli", "hlen", "clicks:pending", check=False).stdout.strip()
    # the 200 warm-up requests in k6's setup() are redirects too, but are not counted in redirects_ok
    clicks_in_db = int(row) if row.isdigit() else None
    accounting = {"redirects_ok_during_run": ok, "setup_warmup_redirects": 200, "clicks_in_database": clicks_in_db,
                  "unflushed_in_redis": pending, "difference_db_minus_expected": None if clicks_in_db is None else clicks_in_db - (ok + 200)}

    healthy_before = phases["before"]["failed_ratio"] is not None and phases["before"]["failed_ratio"] < 0.01
    if not healthy_before:
        print("\n!! INVALID EXPERIMENT: the service was already failing during the healthy phase; do not read the fault results.")
    out = {"label": args.label, "valid": healthy_before, "target": args.target, "mode": args.mode, "rate_req_per_s": args.rate, "note": args.note,
           "miss_ratio": args.miss_ratio, "launch": launch, "fault_at": t_kill, "restore_at": t_restore, "end": series_end,
           "events": events, "phases": phases, "dropped_iterations": k6s.get("dropped_iterations", {}).get("count", 0),
           "click_accounting": accounting, "alerts_seen": alerts_seen, "readiness": health, "prometheus": metrics}
    (res / f"chaos-{args.label}.json").write_text(json.dumps(out, indent=1))

    print("\n=== summary ===")
    for p, v in phases.items():
        print(f"  {p:7} failed={v['failed']}/{(v['failed'] or 0) + (v['succeeded'] or 0)} ({(v['failed_ratio'] or 0) * 100:.2f}%)  latency ms {v['latency_ms']}")
        c = v["cached_link_requests"]
        if args.miss_ratio:
            print(f"          of which requests for CACHED links: failed={c['failed']}/{(c['failed'] or 0) + (c['succeeded'] or 0)}  latency ms {c['latency_ms']}")
    print("  dropped iterations (load the generator could not even send):", out["dropped_iterations"])
    print("  click accounting:", accounting)
    print("  alerts:", {k: v["states"] and {s: round(t - t_kill, 1) for s, t in v["states"].items()} for k, v in alerts_seen.items()})
    bad = [h for h in health if h["readiness_http"] != 200]
    print(f"  readiness probe not-200 in {len(bad)}/{len(health)} samples")


if __name__ == "__main__":
    sys.exit(main())
