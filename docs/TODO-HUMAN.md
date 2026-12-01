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

## 5. Not done, on purpose
- Per-click event stream (Redis Streams / Kafka), analytics endpoints and a charts page (the optional stretch goal).
- Account system, API-key rotation.
- Web UI support for aliases, expiry and one-time links.
- HA Postgres/Redis, Kubernetes manifests, Terraform.
