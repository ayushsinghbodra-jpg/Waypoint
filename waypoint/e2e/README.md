# Browser test

`test_ui.py` drives the real website in Chromium (Playwright) through the whole product, 23 steps:

guest shortening (alias, live availability, expiry, copy, QR image loaded, taken and reserved aliases, rejected URLs) · redirect and statistics drawer ·
guest history · real 404 and 410 pages and the Content-Security-Policy header · API playground and Status page · login redirect for protected pages ·
registration (validation, password meter, duplicate email) · dashboard (create in a dialog, search, `/` shortcut, click counts, owned drawer, QR dialog,
edit with live cache replacement, delete with confirmation) · API key that works, and the old one dying when replaced · theme toggle remembered across reloads ·
logout, then login returning to where you were going · "log out everywhere" ending another browser's session · mobile layout and menu.

It also **fails if the browser reports any console error, uncaught exception or failed request**, which includes Content-Security-Policy violations.
(The tests deliberately provoke 400/401/409 answers, e.g. a wrong password; browsers log those as "Failed to load resource", and only those are ignored.)

## Run it

```bash
pip install playwright
playwright install chromium                 # or set CHROMIUM=/path/to/chrome

# against any running Waypoint:
BASE_URL=http://localhost:8080 SHOTS=/tmp/shots python3 waypoint/e2e/test_ui.py
```

`SHOTS` is optional: a folder for screenshots of the main screens. The test creates a throw-away account (`e2e-<random>@example.com`) and some links.

## Rate limits

All requests come from one address, and a run does about a dozen logins/registrations and dozens of writes within a minute, which is more than the default
limits allow (writes 30/min, login and registration 10/min, reads 300/min). Run it against a server with the limits raised, for example the
load-test overlay (it lifts all of them):

```bash
cd waypoint
docker compose -f docker-compose.yml -f loadtest/docker-compose.loadtest.yml up -d --build app postgres redis
BASE_URL=http://localhost:8080 python3 e2e/test_ui.py
```

or set `API_RATE_LIMIT_CAPACITY`, `READ_RATE_LIMIT_CAPACITY` and `AUTH_RATE_LIMIT_CAPACITY` on the app. Two runs back to back against a default server will hit `429`.

## Notes

- Playwright's `wait_for_function` is not usable: it evaluates a string, which the site's CSP (`script-src 'self'`) correctly forbids. The test polls through `evaluate` instead.
- Only Chromium is covered.
