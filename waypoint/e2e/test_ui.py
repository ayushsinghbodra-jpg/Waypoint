#!/usr/bin/env python3
"""End-to-end test of the Waypoint website in a real browser.

    pip install playwright && playwright install chromium
    BASE_URL=http://localhost:8080 SHOTS=/tmp/shots python3 e2e/test_ui.py

Needs a running Waypoint (any stack). Creates a throw-away account and some links. Exits non-zero on the first
failed step, and also fails if the browser reported any console error, uncaught exception or failed request
(which includes Content-Security-Policy violations). Set CHROMIUM=/path/to/chrome if Playwright's own browser is not installed.
"""
import json, os, re, sys, time, traceback, uuid
from pathlib import Path
from playwright.sync_api import expect, sync_playwright

BASE = os.environ.get("BASE_URL", "http://localhost:8080").rstrip("/")
SHOTS = Path(os.environ["SHOTS"]) if os.environ.get("SHOTS") else None
RUN = uuid.uuid4().hex[:8]
EMAIL = f"e2e-{RUN}@example.com"
PASSWORD = "correct-horse-battery"
NAME = "Ada E2E"
state = {}
PW = []
problems = []
results = []


def shot(page, name):
    if SHOTS:
        page.wait_for_timeout(450)                                # let entrance animations finish
        SHOTS.mkdir(parents=True, exist_ok=True)
        page.screenshot(path=str(SHOTS / f"{name}.png"))


def wait_until(predicate, timeout=6.0):
    """Poll a condition. (page.wait_for_function is not usable here: it needs eval, which the site's CSP forbids.)"""
    deadline = time.time() + timeout
    while time.time() < deadline:
        if predicate():
            return
        time.sleep(0.1)
    raise AssertionError("condition not met in time")


def open_options(scope):
    """Expand the options panel if it is collapsed (it stays open between links, which is intentional)."""
    toggle = scope.get_by_role("button", name=re.compile("Options"))
    if toggle.get_attribute("aria-expanded") != "true":
        toggle.click()


def step(fn):
    steps.append(fn)
    return fn


steps = []


# ---------------------------------------------------------------- guest
@step
def home_loads_and_nav_works(page, ctx):
    page.goto(f"{BASE}/")
    expect(page.get_by_role("heading", level=1)).to_contain_text("Short links")
    expect(page.get_by_label("Long URL to shorten")).to_be_focused()
    expect(page.locator(".menu-toggle")).to_be_hidden()                      # no hamburger on desktop
    shot(page, "01-home")
    for label, heading in [("Features", "Everything a short link should do"), ("API", "Build on Waypoint"), ("Status", "System status")]:
        page.locator(".nav").get_by_role("link", name=label, exact=True).click()
        expect(page.get_by_role("heading", level=1)).to_have_text(heading)
    page.locator(".nav").get_by_role("link", name="Home").click()


@step
def guest_shortens_with_alias_expiry_and_gets_a_result(page, ctx):
    state["alias"] = f"e2e-{RUN}"
    state["target"] = f"https://example.com/e2e/{RUN}/a/very/long/path"
    page.get_by_label("Long URL to shorten").fill(f"example.com/e2e/{RUN}/a/very/long/path")     # no scheme on purpose
    open_options(page)
    alias = page.get_by_label("Custom alias")
    alias.fill("ab")
    expect(page.locator(".alias-status")).to_contain_text("3 to 32")                 # shape error shows instantly
    alias.fill(state["alias"])
    expect(page.locator(".alias-status")).to_contain_text("Available")               # live availability check
    page.get_by_role("button", name="7 days").click()
    shot(page, "02-options")
    page.get_by_role("button", name="Shorten", exact=True).click()
    result = page.locator(".result")
    expect(result).to_be_visible()
    expect(result.locator(".result-link")).to_have_text(re.compile(rf"/r/{state['alias']}$"))
    state["short"] = result.locator(".result-link").inner_text()
    expect(result).to_contain_text("Expires")
    expect(result).to_contain_text("not logged in")
    wait_until(lambda: page.locator(".result-qr img").evaluate("img => img.naturalWidth") > 0)   # the QR image really loaded
    shot(page, "03-result")


@step
def copy_button_puts_the_short_url_on_the_clipboard(page, ctx):
    page.locator(".result-actions").get_by_role("button", name="Copy", exact=True).click()
    expect(page.locator(".toast", has_text="Copied")).to_be_visible()
    assert page.evaluate("navigator.clipboard.readText()") == state["short"]


@step
def an_alias_that_is_taken_is_refused_with_a_reason(page, ctx):
    page.get_by_role("button", name="Shorten another").click()
    page.get_by_label("Long URL to shorten").fill("https://example.com/other")
    open_options(page)
    page.get_by_label("Custom alias").fill(state["alias"])
    expect(page.locator(".alias-status")).to_contain_text("already taken")
    page.get_by_role("button", name="Shorten", exact=True).click()
    expect(page.locator(".result")).to_have_count(0)                                    # nothing was created
    page.get_by_label("Custom alias").fill("admin")
    expect(page.locator(".alias-status")).to_contain_text("reserved")


@step
def bad_input_is_rejected_by_the_form(page, ctx):
    page.get_by_label("Custom alias").fill("")
    for bad, message in [("http://127.0.0.1/admin", "private"), ("ftp://example.com/x", "http")]:
        page.get_by_label("Long URL to shorten").fill(bad)
        page.get_by_role("button", name="Shorten", exact=True).click()
        expect(page.locator(".shorten-card .error-text").first).to_contain_text(re.compile(message, re.I))
    page.get_by_label("Long URL to shorten").fill("")


@step
def the_short_link_redirects_and_the_statistics_drawer_shows_the_click(page, ctx):
    res = ctx.request.get(state["short"], max_redirects=0)
    assert res.status == 307, res.status
    assert res.headers["location"] == state["target"], res.headers
    page.get_by_label("Long URL to shorten").fill(f"example.com/e2e/{RUN}/second")
    page.get_by_role("button", name="Shorten", exact=True).click()
    page.locator(".result-actions").get_by_role("button", name="Statistics").click()
    drawer = page.locator(".drawer")
    expect(drawer).to_be_visible()
    expect(drawer.locator(".mono").first).to_be_visible()
    page.keyboard.press("Escape")
    expect(drawer).to_have_count(0)
    # the first link now has one click: look it up through "Check any link"
    page.get_by_placeholder("Paste a short link or just its code").fill(state["short"])
    page.get_by_role("button", name="Show statistics").click()
    expect(page.locator(".drawer .big-number")).to_have_text("1", timeout=6000)
    expect(page.locator(".drawer .chart rect.bar").first).to_be_visible()
    expect(page.locator(".drawer")).to_contain_text("Standard link")
    shot(page, "04-stats-drawer")
    page.keyboard.press("Escape")


@step
def guest_history_lists_links_and_can_remove_them(page, ctx):
    expect(page.locator(".recent-item").first).to_be_visible()
    count = page.locator(".recent-item").count()
    assert count >= 2, count
    page.get_by_role("button", name=f"Remove {state['alias']} from this list").click()
    expect(page.locator(".recent-item")).to_have_count(count - 1)


@step
def one_time_and_expired_pages_are_real_http_errors(page, ctx):
    r = ctx.request.get(f"{BASE}/r/does-not-exist-{RUN}", max_redirects=0)
    assert r.status == 404 and "Short URL not found" in r.text(), r.status
    created = ctx.request.post(f"{BASE}/api/shorturl", data={"url": "https://example.com/once", "oneTime": True})
    code = created.json()["response"]["code"]
    assert ctx.request.get(f"{BASE}/r/{code}", max_redirects=0).status == 307
    gone = ctx.request.get(f"{BASE}/r/{code}", max_redirects=0)
    assert gone.status == 410 and "no longer available" in gone.text(), gone.status
    for path in ("/", "/js/main.js"):
        csp = ctx.request.get(BASE + path).headers.get("content-security-policy", "")
        assert "script-src 'self'" in csp, (path, csp)


@step
def status_and_api_pages_work(page, ctx):
    page.goto(f"{BASE}/#/status")
    expect(page.locator(".status-banner")).to_contain_text("All systems operational")
    expect(page.locator(".component")).to_have_count(3)
    shot(page, "05-status")
    page.goto(f"{BASE}/#/api")
    page.locator(".chip", has_text="Check an alias").click()
    page.get_by_role("button", name="Send request").click()
    expect(page.locator(".playground-out")).to_contain_text("HTTP 200")
    expect(page.locator(".playground-out")).to_contain_text('"available"')
    page.locator("details.endpoint").first.locator("summary").click()
    expect(page.locator("details.endpoint").first.locator("pre")).to_contain_text("curl")
    shot(page, "06-api")
    page.goto(f"{BASE}/#/no-such-page")
    expect(page.get_by_role("heading", level=1)).to_have_text("This page does not exist")


# ---------------------------------------------------------------- accounts
@step
def protected_pages_send_guests_to_login(page, ctx):
    page.goto(f"{BASE}/#/dashboard")
    expect(page).to_have_url(re.compile(r"#/login\?next="))
    expect(page.get_by_role("heading", level=1)).to_have_text("Welcome back")


@step
def registration_validates_and_signs_you_in(page, ctx):
    page.get_by_role("link", name="Create a free account").click()
    page.get_by_label("Name").fill(NAME)
    page.get_by_label("Email").fill(EMAIL)
    password = page.get_by_label("Password", exact=True)
    password.fill("abc")
    page.get_by_role("button", name="Create account").click()
    expect(page.locator(".form-error")).to_contain_text("at least 8")
    password.fill("password")
    expect(page.locator(".strength")).to_have_attribute("data-level", "1")             # weak, and it says so
    password.fill(PASSWORD)
    expect(page.locator(".strength")).to_have_attribute("data-level", re.compile("[34]"))
    page.get_by_role("button", name="Show password").click()
    expect(password).to_have_attribute("type", "text")
    shot(page, "07-register")
    page.get_by_role("button", name="Create account").click()
    expect(page).to_have_url(re.compile(r"#/dashboard"))
    expect(page.locator("button.avatar")).to_be_visible()
    expect(page.get_by_role("heading", level=1)).to_have_text(re.compile(r"(सुप्रभात|नमस्ते|शुभ संध्या), Ada"))   # Hindi greeting by time of day


@step
def a_second_registration_with_the_same_email_is_refused(page, ctx):
    other = ctx.browser.new_context()
    p2 = other.new_page()
    p2.goto(f"{BASE}/#/register")
    p2.get_by_label("Name").fill("Someone")
    p2.get_by_label("Email").fill(EMAIL.upper())
    p2.get_by_label("Password", exact=True).fill(PASSWORD)
    p2.get_by_role("button", name="Create account").click()
    expect(p2.locator(".error-text")).to_contain_text("already exists")
    other.close()


@step
def the_dashboard_starts_empty_then_creates_links(page, ctx):
    expect(page.locator(".empty")).to_contain_text("No links yet")
    shot(page, "08-dashboard-empty")
    page.get_by_role("button", name="New link").first.click()
    modal = page.locator(".modal")
    expect(modal).to_be_visible()
    state["dash_target"] = f"https://example.com/dash/{RUN}/one"
    modal.get_by_label("Long URL to shorten").fill(state["dash_target"])
    modal.get_by_role("button", name="Shorten", exact=True).click()
    expect(modal.locator(".result")).to_contain_text("Saved to your account")
    state["dash_code"] = modal.locator(".result-link").inner_text().rsplit("/", 1)[1]
    page.keyboard.press("Escape")
    expect(modal).to_have_count(0)
    expect(page.locator("table.links tbody tr")).to_have_count(1)
    expect(page.locator("table.links")).to_contain_text(state["dash_code"])
    # a second one, with an alias and a one-time flag
    state["alias2"] = f"e2e2-{RUN}"
    page.get_by_role("button", name="New link").first.click()
    modal = page.locator(".modal")
    modal.get_by_label("Long URL to shorten").fill(f"example.com/dash/{RUN}/two")
    open_options(modal)
    modal.get_by_label("Custom alias").fill(state["alias2"])
    expect(modal.locator(".alias-status")).to_contain_text("Available")
    modal.locator(".switch").click()
    modal.get_by_role("button", name="Shorten", exact=True).click()
    expect(modal.locator(".result")).to_contain_text("One-time")
    page.keyboard.press("Escape")
    expect(page.locator("table.links tbody tr")).to_have_count(2)
    expect(page.locator(".stat-card").first).to_contain_text("2")


@step
def search_filters_the_table(page, ctx):
    search = page.get_by_label("Search your links")
    search.fill(state["alias2"])
    expect(page.locator("table.links tbody tr")).to_have_count(1)
    search.fill("zzz-nothing-matches")
    expect(page.locator(".empty")).to_contain_text("No matching links")
    search.fill("")
    expect(page.locator("table.links tbody tr")).to_have_count(2)
    page.keyboard.press("Escape")
    page.mouse.click(5, 300)
    page.keyboard.press("/")
    expect(search).to_be_focused()                                                    # the / shortcut


@step
def clicks_show_up_in_the_table_and_the_owned_drawer_has_edit_and_delete(page, ctx):
    for _ in range(2):
        assert ctx.request.get(f"{BASE}/r/{state['dash_code']}", max_redirects=0).status == 307
    page.reload()
    row = page.locator("table.links tbody tr", has_text=state["dash_code"])
    expect(row.locator("td.num")).to_have_text("2", timeout=6000)
    shot(page, "09-dashboard")
    page.get_by_role("button", name=f"Statistics for {state['dash_code']}").first.click()
    drawer = page.locator(".drawer")
    expect(drawer.get_by_role("button", name="Edit")).to_be_visible()
    expect(drawer.get_by_role("button", name="Delete")).to_be_visible()
    expect(drawer).to_contain_text(state["dash_target"])                              # owners see the destination
    expect(drawer.locator(".big-number")).to_have_text("2", timeout=6000)
    shot(page, "10-drawer-owned")
    page.keyboard.press("Escape")


@step
def qr_dialog_offers_sizes_and_a_download(page, ctx):
    page.get_by_role("button", name=f"QR code for {state['dash_code']}").click()
    modal = page.locator(".modal")
    expect(modal.locator("img")).to_have_attribute("src", re.compile(r"qr\.png\?size=512"))
    modal.get_by_role("button", name=re.compile("Large")).click()
    expect(modal.locator("img")).to_have_attribute("src", re.compile(r"size=1024"))
    expect(modal.get_by_role("link", name="Download PNG")).to_have_attribute("href", re.compile(r"size=1024"))
    shot(page, "11-qr")
    page.keyboard.press("Escape")


@step
def editing_changes_the_destination_live(page, ctx):
    ctx.request.get(f"{BASE}/r/{state['dash_code']}", max_redirects=0)                 # make sure it is cached
    page.get_by_role("button", name=f"Edit {state['dash_code']}").click()
    modal = page.locator(".modal")
    state["new_target"] = f"https://example.com/dash/{RUN}/edited"
    # keyboard focus must stay inside the dialog however many times Tab is pressed (forwards and backwards)
    for key in ["Tab"] * 14 + ["Shift+Tab"] * 14:
        page.keyboard.press(key)
        assert page.evaluate("document.activeElement.closest('.modal') !== null"), f"focus left the dialog on {key}"
    modal.get_by_label("Destination URL").fill(state["new_target"])
    modal.get_by_role("button", name="1 day").click()
    shot(page, "12-edit")
    modal.get_by_role("button", name="Save changes").click()
    expect(page.locator(".toast", has_text="Link updated")).to_be_visible()
    expect(page.locator("table.links tbody tr", has_text=state["dash_code"])).to_contain_text("edited")
    res = ctx.request.get(f"{BASE}/r/{state['dash_code']}", max_redirects=0)
    assert res.headers["location"] == state["new_target"], res.headers                 # the cached entry was replaced
    # invalid destinations are refused with the server's reason
    page.get_by_role("button", name=f"Edit {state['dash_code']}").click()
    modal = page.locator(".modal")
    modal.get_by_label("Destination URL").fill("http://192.168.1.1/")
    modal.get_by_role("button", name="Save changes").click()
    expect(modal.locator(".error-text")).to_contain_text("not allowed")
    page.keyboard.press("Escape")


@step
def delete_asks_first_then_removes_the_link(page, ctx):
    page.get_by_role("button", name=f"Delete {state['alias2']}").click()
    confirm = page.locator(".modal")
    expect(confirm).to_contain_text("cannot be undone")
    confirm.get_by_role("button", name="Cancel").click()
    expect(page.locator("table.links tbody tr")).to_have_count(2)
    page.get_by_role("button", name=f"Delete {state['alias2']}").click()
    page.locator(".modal").get_by_role("button", name="Delete link").click()
    expect(page.locator(".toast", has_text="Link deleted")).to_be_visible()
    expect(page.locator("table.links tbody tr")).to_have_count(1)
    assert ctx.request.get(f"{BASE}/r/{state['alias2']}", max_redirects=0).status == 404


@step
def the_account_page_creates_an_api_key_that_works(page, ctx):
    page.locator("button.avatar").click()
    page.get_by_role("menuitem", name=re.compile("Account")).click()
    expect(page.get_by_role("heading", level=1)).to_have_text("Account")
    expect(page.locator(".card").first).to_contain_text(EMAIL)
    page.get_by_role("button", name="Generate an API key").click()
    key_box = page.locator(".code-block pre").first
    expect(key_box).to_contain_text("wpk_")
    key = key_box.inner_text().strip()
    shot(page, "13-account-key")
    # the key authenticates API calls, and the link it creates belongs to this account
    api = PW[0].request.new_context(base_url=BASE, extra_http_headers={"X-API-Key": key})
    created = api.post("/api/shorturl", data={"url": "https://example.com/from-api", "alias": f"api-{RUN}"})
    assert created.status == 201, created.text()
    page.goto(f"{BASE}/#/dashboard")
    expect(page.locator("table.links")).to_contain_text(f"api-{RUN}")
    page.goto(f"{BASE}/#/account")
    page.get_by_role("button", name="Generate a new key").click()
    page.locator(".modal").get_by_role("button", name="Generate new key").click()
    expect(page.locator(".code-block pre").first).not_to_have_text(key)
    assert api.post("/api/shorturl", data={"url": "https://example.com/old-key"}).status == 401     # the old key is dead
    api.dispose()


@step
def theme_toggle_switches_and_remembers(page, ctx):
    page.goto(f"{BASE}/#/dashboard")
    before = page.evaluate("document.documentElement.dataset.theme")
    page.get_by_role("button", name=re.compile("Switch to (dark|light) theme")).click()
    after = page.evaluate("document.documentElement.dataset.theme")
    assert before != after, (before, after)
    shot(page, "14-dark-dashboard")
    page.reload()
    assert page.evaluate("document.documentElement.dataset.theme") == after              # remembered across reloads
    page.get_by_role("button", name=re.compile("Switch to (dark|light) theme")).click()


@step
def logout_then_login_returns_to_where_you_were_going(page, ctx):
    page.locator("button.avatar").click()
    page.get_by_role("menuitem", name="Log out").click()
    expect(page.locator(".toast", has_text="logged out")).to_be_visible()
    expect(page.get_by_role("link", name="Log in").first).to_be_visible()
    page.goto(f"{BASE}/#/dashboard")
    expect(page).to_have_url(re.compile(r"#/login\?next="))
    page.get_by_label("Email").fill(EMAIL)
    page.get_by_label("Password", exact=True).fill("wrong-password-123")
    page.get_by_role("button", name="Log in", exact=True).click()
    expect(page.locator(".form-error")).to_contain_text("Invalid email or password")
    page.get_by_label("Password", exact=True).fill(PASSWORD)
    page.get_by_role("button", name="Log in", exact=True).click()
    expect(page).to_have_url(re.compile(r"#/dashboard"))                                 # back where we were headed
    expect(page.locator("table.links")).to_be_visible()


@step
def log_out_everywhere_ends_other_sessions(page, ctx):
    other = ctx.browser.new_context()
    p2 = other.new_page()
    p2.goto(f"{BASE}/#/login")
    p2.get_by_label("Email").fill(EMAIL)
    p2.get_by_label("Password", exact=True).fill(PASSWORD)
    p2.get_by_role("button", name="Log in", exact=True).click()
    expect(p2).to_have_url(re.compile(r"#/dashboard"))
    page.goto(f"{BASE}/#/account")
    page.get_by_role("button", name="Log out everywhere").click()
    page.locator(".modal").get_by_role("button", name="Log out everywhere").click()
    expect(page.get_by_role("heading", level=1)).to_contain_text("Short links")
    p2.reload()
    expect(p2.get_by_role("link", name="Log in").first).to_be_visible()                  # the other browser lost its session
    other.close()


@step
def the_mobile_layout_has_a_working_menu(page, ctx):
    phone = ctx.browser.new_context(viewport={"width": 390, "height": 800})
    p = phone.new_page()
    p.on("console", lambda m: problems.append(f"mobile console.{m.type}: {m.text}") if m.type == "error" else None)
    p.goto(f"{BASE}/")
    expect(p.locator(".menu-toggle")).to_be_visible()
    expect(p.locator(".nav")).to_be_hidden()
    p.locator(".menu-toggle").click()
    expect(p.locator(".nav")).to_be_visible()
    p.locator(".nav").get_by_role("link", name="Features").click()
    expect(p.locator(".nav")).to_be_hidden()
    assert p.evaluate("document.documentElement.scrollWidth <= window.innerWidth + 1"), "horizontal scroll on mobile"
    p.goto(f"{BASE}/#/")
    shot(p, "15-mobile")
    phone.close()


# ---------------------------------------------------------------- runner
def main():
    launch = {"executable_path": os.environ["CHROMIUM"]} if os.environ.get("CHROMIUM") else {}
    failed = False
    with sync_playwright() as p:
        browser = p.chromium.launch(**launch)
        ctx = browser.new_context(viewport={"width": 1280, "height": 800})
        ctx.grant_permissions(["clipboard-read", "clipboard-write"], origin=BASE)
        PW.append(p)
        page = ctx.new_page()
        page.set_default_timeout(6000)
        page.on("console", lambda m: problems.append(f"console.{m.type}: {m.text}") if m.type in ("error", "warning") else None)
        page.on("pageerror", lambda e: problems.append(f"pageerror: {e}"))
        page.on("requestfailed", lambda r: problems.append(f"requestfailed: {r.url} {r.failure}"))
        for fn in steps:
            name = fn.__name__.replace("_", " ")
            started = time.time()
            try:
                fn(page, ctx)
                print(f"PASS  {name}  ({time.time() - started:.1f}s)")
                results.append((name, True))
            except Exception as e:  # noqa: BLE001
                failed = True
                print(f"FAIL  {name}\n      {type(e).__name__}: {str(e).splitlines()[0] if str(e) else ''}")
                traceback.print_exc(limit=3)
                shot(page, f"FAIL-{fn.__name__}")
                results.append((name, False))
                break
        browser.close()
    # a CSP violation, a 404 for a script, or any uncaught error shows up here
    # The tests deliberately provoke 400/401/409 answers (bad URL, wrong password, duplicate email). Browsers log each
    # one as "Failed to load resource", which is expected noise; anything else is a real problem.
    expected = re.compile(r"Failed to load resource: the server responded with a status of (400|401|409)")
    real = [x for x in problems if not expected.search(x)]
    print(f"\n{sum(ok for _, ok in results)}/{len(steps)} steps passed")
    print("browser problems:", json.dumps(real, indent=1) if real else "none")
    return 1 if failed or real else 0


if __name__ == "__main__":
    sys.exit(main())
