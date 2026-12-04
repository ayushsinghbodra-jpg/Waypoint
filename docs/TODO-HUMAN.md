# Things only you can do

Everything here needs an account, a secret, money, a decision, or your own judgement. Nothing was pushed:
the work lives on the local branch `hardening` (commits are listed with `git log --oneline main..hardening`).

## 1. Review and publish
1. Read every diff yourself: `git log -p main..hardening`. You should be able to explain each design choice in an interview.
2. When you are happy: `git push -u origin hardening`, then open a pull request.
3. Watch the first CI run (`.github/workflows/ci.yml`). It has two jobs: `build-and-test` (Gradle build with Testcontainers) and `docker`
   (builds the image, starts the production compose stack, smoke-tests it). Every command in it was run locally, but the workflow itself has
   never run on GitHub. If the `docker` job is flaky or too slow, the smoke test step can be dropped without losing the image build.
4. Repository settings (GitHub): require the CI checks on `main` via branch protection; no repository secrets are needed by the workflow.

## 2. Decisions that are yours
- **Java version:** the build uses Java 25 LTS (only JDK installed; Java 26 is not an LTS). Change `build.gradle` and the `Dockerfile` together if you prefer 26.
- **Hashids vs random codes:** see "Design decisions" in the README. If links must not be guessable, switch to random codes.
- **Open owner registration:** `POST /api/owners` is public and only rate-limited. Decide whether to gate it (an admin token, invite codes, or removing the endpoint).
- **Line endings:** `.gitattributes` now forces LF for the whole repo (`* text=auto eol=lf`). Tell collaborators on Windows.

## 3. Outside the repo (costs money or needs your credentials)
- **Domain and TLS:** point a DNS A record at your server, open ports 80/443, set `SITE_ADDRESS=your.domain` and `BASE_URL=https://your.domain/`.
  Caddy obtains certificates automatically. If another proxy or CDN sits in front of Caddy, add its addresses to Caddy's `trusted_proxies`
  and to the app's `TRUSTED_PROXIES`, or every client will look like the CDN.
- **Server and cloud deployment:** the production compose file runs on any single Linux host with Docker. Cloud infrastructure (AWS from the original
  README, Terraform, a managed Postgres/Redis) was not built because it needs your account and costs money.
- **Secrets on the server:** run `./infra/docker/generate-secrets.sh` there and back the files up. Rotating `HASH_ID_SALT` is safe for existing links
  (their codes are stored) and only changes codes generated afterwards.
- **Backups:** nothing backs up the Postgres volume. Set up `pg_dump` (or your host's snapshots) and test a restore.
- **Delete the local test secrets** I generated while verifying the production stack: the files in `waypoint/infra/docker/secrets/`
  (they are gitignored and were only ever used for a throwaway local stack).

## 4. Numbers and screenshots for your portfolio
- Run `waypoint/loadtest/` on *your* hardware and record the machine specs next to the results. The numbers in the repo come from one laptop with other
  containers running and must not be quoted as production capacity. Do not round or "improve" them; the README of the load tests explains the noise.
- Take Grafana screenshots (dashboard "Waypoint overview" under load) and a screenshot of the UI for the README.
- Resume bullets and the interview story should be in your own words. Honest claims that are backed by what is in this repo: a race condition found and fixed
  with a regression test; a zero-downtime-style schema migration that preserved existing links (tested); buffered counters that stayed exact under load;
  and a benchmark that showed buffering is not a free win (decisive for hot links, no gain for spread traffic).

## 4b. Alerting, tracing and chaos follow-ups
- **Alert delivery:** Prometheus evaluates the rules in `waypoint/infra/prometheus/rules/slo.yml`, but nothing routes them anywhere. Add Alertmanager with a receiver you own (Slack webhook, PagerDuty, email); that needs your credentials.
- **Tune the SLOs:** 99.9% availability / 99% under 100 ms are reasonable starting points, not measured facts about your traffic. Re-check after a few weeks of real data, and decide the real retention (Prometheus here keeps 7-15 days; a 30-day SLO report needs more).
- **External probe:** nothing checks the service from outside (DNS, TLS, the proxy). A blackbox exporter or a hosted uptime check would.
- **Durable traces:** Jaeger keeps traces in memory and loses them on restart. Swap in Tempo or Elasticsearch if you want history.
- **Alert latency:** `WaypointRedisDegraded` fired about 43 s after the fault in the chaos run. Decide whether that is acceptable for a page.
- **Untested chaos cases:** Redis AOF recovery after a kill (the production compose enables it, but the experiment used the dev Redis without it), several real app instances, slow-but-alive dependencies, network loss. See "Not covered" in `docs/CHAOS.md`.
- The loadtest `results/` folder now also holds large raw files (a 1 MB thread dump, chaos JSON). Keep or delete as you prefer; they are only evidence.

## 4c. The website and accounts
- **Decide what accounts should become.** Today: email + password, 14-day sessions, no email verification, no password reset, no 2FA, no account deletion, no change of email or password. For anything public you almost certainly want at least email verification and a password reset, which need an email provider (your account and credentials).
- **Registration is open** and says when an email is taken. Decide whether that is acceptable, or whether sign-up needs an invite or a confirmation step.
- **Have a Hindi speaker check the Devanagari.** I added short Hindi phrases (नमस्ते, सुप्रभात, शुभ संध्या, यह कैसे काम करता है, खूबियाँ, लिंक जाँचें, शुरू करें, आपका लिंक तैयार है, वापसी पर स्वागत है, खाता बनाएँ, यह पृष्ठ नहीं मिला, यह लिंक नहीं मिला, यह लिंक अब उपलब्ध नहीं है, स्थिति, सरल · सुरक्षित · तेज़). I am confident they are correct and natural, but I cannot ask a native speaker, and the tone (formal or friendly) is your call. A full Hindi translation with a language switch was not built.
- **Fonts:** headings use a serif stack (Noto Serif, then Georgia and friends) and Devanagari uses Noto Sans Devanagari if the visitor's device has it. Nothing is downloaded (no web fonts), so on a device without those fonts the browser's own fallback is used and the look will differ a little. Bundling a font such as Noto Serif and Noto Sans Devanagari under `static/fonts/` would make it identical everywhere.
- **The ornament is my interpretation** of toran, mandala, paisley and jali from a general sense of the motifs. If this is for a specific community, region or client, ask them whether the motifs and colours feel right (and not, say, generic or mixed up) before launch.
- **Look at it yourself.** I checked the design from screenshots at 1280 and 390 pixels and with keyboard navigation, in Chromium only. Try Firefox and Safari, a real phone, and a screen reader; I did none of those.
- **Copy and branding.** The wording, the name "Waypoint", the colours and the logo mark are my choices. Change them to yours. There are no Terms, Privacy or cookie pages (the site sets only the login cookie and a theme preference in local storage), which a public site usually needs.
- **Run the browser test in CI:** there is an optional manual/label-triggered job (`e2e`), but it has never run on GitHub.
- **Portfolio:** take your own screenshots (`SHOTS=… python3 waypoint/e2e/test_ui.py` writes a set) and a short screen recording of the dashboard.

## 5. Not done, on purpose
- Per-click event stream (Redis Streams / Kafka), analytics endpoints and a charts page (the optional stretch goal).
- Account system, API-key rotation.
- Web UI support for aliases, expiry and one-time links.
- HA Postgres/Redis, Kubernetes manifests, Terraform.
