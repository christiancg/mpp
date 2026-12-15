import http.client
import os
import subprocess
import sys
import tempfile
import threading
import time
import urllib.parse

import base_utils as bu
import http_utils as hu
from base_utils import check, check_status, section
from oidc_fixture import CLIENT_ID, CLIENT_SECRET, MAIL_KEY, OidcProvider

HOST = "127.0.0.1"
PORT = int(os.environ.get("EXAMPLES_TEST_PORT", "9470"))
HTTP_PORT = int(os.environ.get("EXAMPLES_HTTP_PORT", "9471"))
PROJECT = "auth_example"
BASE = f"/{PROJECT}"
EXAMPLE = os.path.join(bu.REPO_ROOT, "examples", "auth")
CLIENT_TIMEOUT_S = 120
PASSWORD = "correct horse battery"

bu.configure(host=HOST, port=PORT, username="admin", password=bu.PASSWORD)
HTTP = hu.HttpTarget(HOST, HTTP_PORT)


class Browser:
    def __init__(self):
        self.cookies = {}

    def remember(self, reply: hu.Reply) -> hu.Reply:
        for line in reply.header_values.get("set-cookie", []):
            name, _, rest = line.partition("=")
            value = rest.split(";", 1)[0]
            if "max-age=0" in line.lower():
                self.cookies.pop(name, None)
            else:
                self.cookies[name] = value
        return reply

    def headers(self, extra: dict | None = None) -> dict:
        headers = dict(extra or {})
        if self.cookies:
            headers["Cookie"] = "; ".join(f"{name}={value}" for name, value in self.cookies.items())
        return headers

    def get(self, path: str, extra: dict | None = None) -> hu.Reply:
        return self.remember(HTTP.request("GET", path, headers=self.headers(extra)))

    def post(self, path: str, body=None) -> hu.Reply:
        return self.remember(HTTP.request("POST", path, body=body, headers=self.headers()))

    def follow(self, url: str) -> hu.Reply:
        return self.get(urllib.parse.urlsplit(url)._replace(scheme="", netloc="").geturl())


def visit(url: str) -> hu.Reply:
    parts = urllib.parse.urlsplit(url)
    connection = http.client.HTTPConnection(parts.hostname or HOST, parts.port, timeout=15)
    try:
        connection.request("GET", parts._replace(scheme="", netloc="").geturl())
        response = connection.getresponse()
        return hu.Reply(response.status, response.getheaders(), response.read())
    finally:
        connection.close()


def client(cwd: str, *args) -> subprocess.CompletedProcess:
    command = ["java", "-jar", bu.JAR_PATH, *args, "--port", str(PORT), "--password", bu.PASSWORD]
    return subprocess.run(command, capture_output=True, cwd=cwd, timeout=CLIENT_TIMEOUT_S)


def save_resource(conn: bu.Conn, name: str, kind: str, value) -> dict:
    return conn.send({"type": "SAVE_RESOURCE", "projectName": PROJECT, "name": name, "kind": kind, "value": value})


def count(conn: bu.Conn, collection: str, field: str, value) -> int:
    response = conn.send({"type": "AGGREGATE", "projectName": PROJECT, "collectionName": collection,
                          "aggregationSteps": [{"type": "FILTER", "operator": {
                              "fieldOperatorType": "EQUALS", "field": field, "value": value}}]})
    return len(response.get("results") or [])


def signup(browser: Browser, email: str, password: str = PASSWORD) -> hu.Reply:
    return browser.post(f"{BASE}/auth/signup", {"email": email, "password": password})


def login(browser: Browser, email: str, password: str = PASSWORD) -> hu.Reply:
    return browser.post(f"{BASE}/auth/login", {"email": email, "password": password})


def test_push_and_configure(conn: bu.Conn, work_dir: str, provider: OidcProvider):
    section("examples/auth pushes as is and takes its endpoints and secrets from resources")
    pushed = client(work_dir, "--push", EXAMPLE, "--project", PROJECT)
    check("--push of examples/auth exits 0", pushed.returncode == 0, pushed.stderr.decode() + pushed.stdout.decode())
    collections = conn.send({"type": "LIST_COLLECTIONS", "projectName": PROJECT}).get("collections") or []
    check("every collection exists after the push", set(collections) == {
        "emails", "login_attempts", "oauth_states", "outbox", "password_resets", "sessions", "users"}, f"{collections}")
    callback = urllib.parse.urlunsplit(("http", f"{HOST}:{HTTP_PORT}", f"{BASE}/auth/google/callback", "", ""))
    check_status("point the google config at the stand-in provider", save_resource(conn, "google", "config", {
        "clientId": CLIENT_ID, "issuer": provider.base, "authorizeUrl": f"{provider.base}/authorize",
        "tokenUrl": f"{provider.base}/token", "jwksUrl": f"{provider.base}/jwks", "redirectUri": callback,
        "afterSignIn": "https://app.example.com/"}), "OK")
    check_status("point the mail config at the stand-in provider", save_resource(conn, "mail", "config", {
        "url": f"{provider.base}/send", "from": "Shop <no-reply@example.com>",
        "resetPage": "https://app.example.com/reset-password"}), "OK")
    check_status("set the client secret", save_resource(conn, "googleClientSecret", "secret", CLIENT_SECRET), "OK")
    check_status("set the mail key", save_resource(conn, "mailApiKey", "secret", MAIL_KEY), "OK")


def test_signup_sessions_and_logout(conn: bu.Conn):
    section("Sign-up, sessions by cookie or bearer, and logout")
    anonymous = Browser()
    denied = anonymous.get(f"{BASE}/api/me")
    check("/api/me without a session is 401 with WWW-Authenticate", denied.status == 401
          and denied.headers.get("www-authenticate") == "Bearer", f"{denied.status} {denied.headers}")
    weak = signup(anonymous, "ann@example.com", "short")
    check("a short password is 400", weak.status == 400, f"{weak.status} {weak.text()}")
    ann = Browser()
    created = signup(ann, "  Ann@Example.COM ")
    check("sign-up answers 201 with the normalized email", created.status == 201
          and created.json().get("email") == "ann@example.com", f"{created.status} {created.text()}")
    cookie = created.headers.get("set-cookie", "")
    check("the session cookie is HttpOnly, Secure and SameSite=Lax",
          all(flag in cookie for flag in ("HttpOnly", "Secure", "SameSite=Lax")), cookie)
    stored = conn.send({"type": "FIND_BY_ID", "projectName": PROJECT, "collectionName": "users",
                        "_id": created.json().get("userId")})
    check("only a scrypt hash of the password is stored",
          (stored.get("object") or {}).get("passwordHash", "").startswith("scrypt$")
          and PASSWORD not in str(stored), f"{stored}")
    again = signup(Browser(), "ann@EXAMPLE.com", "another long password")
    check("the same email in another case is 409", again.status == 409, f"{again.status} {again.text()}")
    me = ann.get(f"{BASE}/api/me")
    check("/api/me with the cookie answers the user", me.status == 200
          and me.json().get("email") == "ann@example.com", f"{me.status} {me.text()}")
    bearer = HTTP.request("GET", f"{BASE}/api/me", headers={"Authorization": f"Bearer {ann.cookies.get('sid')}"})
    check("the same token works as a bearer token", bearer.status == 200, f"{bearer.status} {bearer.text()}")
    forged = HTTP.request("GET", f"{BASE}/api/me", headers={"Authorization": "Bearer forged"})
    check("a forged token is 401", forged.status == 401, f"{forged.status}")
    other = Browser()
    check("login with the right password is 200", login(other, "ANN@example.com").status == 200, "")
    logged_out = other.post(f"{BASE}/auth/logout")
    check("logout is 204 and clears the cookie", logged_out.status == 204 and "sid" not in other.cookies,
          f"{logged_out.status} {other.cookies}")
    check("the logged-out session is refused", other.get(f"{BASE}/api/me").status == 401, "")
    check("another session of the same user still works", ann.get(f"{BASE}/api/me").status == 200, "")


def test_concurrent_signups(conn: bu.Conn):
    section("Concurrent sign-ups for one email create one user")
    statuses = []
    lock = threading.Lock()

    def attempt():
        status = signup(Browser(), "race@example.com").status
        with lock:
            statuses.append(status)

    threads = [threading.Thread(target=attempt) for _ in range(8)]
    for thread in threads:
        thread.start()
    for thread in threads:
        thread.join()
    check("exactly one sign-up is 201 and the rest are 409",
          sorted(statuses) == [201] + [409] * 7, f"{sorted(statuses)}")
    check("exactly one user row exists", count(conn, "users", "email", "race@example.com") == 1, "")


def test_login_throttling(conn: bu.Conn):
    section("Five wrong passwords lock the email for the window")
    browser = Browser()
    statuses = [login(browser, "ann@example.com", "wrong password").status for _ in range(5)]
    check("each wrong password is 401", statuses == [401] * 5, f"{statuses}")
    locked = login(browser, "ann@example.com")
    check("the right password is then 429 with Retry-After", locked.status == 429
          and int(locked.headers.get("retry-after", "0")) > 0, f"{locked.status} {locked.headers}")
    unknown = login(browser, "nobody@example.com", "whatever password")
    check("an unknown email is 401 too", unknown.status == 401, f"{unknown.status}")
    check_status("clear the lock", conn.send({"type": "DELETE", "projectName": PROJECT,
                                              "collectionName": "login_attempts",
                                              "condition": {"fieldOperatorType": "SMALLER_THAN", "field": "until",
                                                            "value": 10 ** 15}}), "OK")
    check("login works once the lock is gone", login(browser, "ann@example.com").status == 200, "")


def test_password_reset(provider: OidcProvider):
    section("A password reset mails a single-use link and signs every session out")
    ann = Browser()
    login(ann, "ann@example.com")
    unknown = Browser().post(f"{BASE}/auth/password-reset", {"email": "nobody@example.com"})
    check("a reset for an unknown email is 202 too", unknown.status == 202, f"{unknown.status}")
    requested = Browser().post(f"{BASE}/auth/password-reset", {"email": "ann@example.com"})
    check("a reset for a known email is 202", requested.status == 202, f"{requested.status}")
    check("the outbox trigger mails one link", bu.wait_until(lambda: len(provider.mails) == 1, 15),
          f"{provider.mails}")
    mail = provider.mails[0] if provider.mails else {}
    token = mail.get("text", "").rpartition("token=")[2]
    check("the mail goes to the user", mail.get("to") == "ann@example.com" and token != "", f"{mail}")
    confirm = f"{BASE}/auth/password-reset/confirm"
    check("a wrong token is 400", Browser().post(confirm, {"token": "nope", "password": "a new password"}).status
          == 400, "")
    reset = Browser().post(confirm, {"token": token, "password": "a brand new password"})
    check("the right token is 204", reset.status == 204, f"{reset.status} {reset.text()}")
    reused = Browser().post(confirm, {"token": token, "password": "yet another password"})
    check("the token works only once", reused.status == 400, f"{reused.status}")
    check("the old session is signed out", ann.get(f"{BASE}/api/me").status == 401, "")
    check("the old password is refused", login(Browser(), "ann@example.com").status == 401, "")
    check("the new password works", login(Browser(), "ann@example.com", "a brand new password").status == 200, "")


def sign_in_with_google(browser: Browser, login_hint: str | None = None) -> tuple[hu.Reply, str]:
    started = browser.get(f"{BASE}/auth/google")
    authorize = started.headers.get("location", "")
    if login_hint is not None:
        authorize += "&" + urllib.parse.urlencode({"login_hint": login_hint})
    callback = visit(authorize).headers.get("location", "")
    return browser.follow(callback), callback


def test_google_sign_in(conn: bu.Conn, provider: OidcProvider):
    section("Sign in with Google: PKCE, state bound to the browser, a verified id_token")
    browser = Browser()
    started = browser.get(f"{BASE}/auth/google")
    query = dict(urllib.parse.parse_qsl(urllib.parse.urlsplit(started.headers.get("location", "")).query))
    check("the start redirects to the provider with S256 PKCE, state and nonce", started.status == 302
          and query.get("code_challenge_method") == "S256" and bool(query.get("state")) and bool(query.get("nonce"))
          and query.get("client_id") == CLIENT_ID, f"{started.status} {query}")
    check("the start binds the state to the browser", browser.cookies.get("oauth") == query.get("state"),
          f"{browser.cookies}")
    finished, callback = sign_in_with_google(Browser(), None)
    check("the callback signs the user in and redirects", finished.status == 302
          and finished.headers.get("location") == "https://app.example.com/"
          and any(line.startswith("sid=") for line in finished.header_values.get("set-cookie", [])),
          f"{finished.status} {finished.headers}")
    last = provider.token_requests[-1] if provider.token_requests else {}
    check("the token request carried the secret and the PKCE verifier",
          last.get("client_secret") == CLIENT_SECRET and bool(last.get("code_verifier")), f"{last}")
    linked = Browser()
    sign_in_with_google(linked, "ann@example.com")
    me = linked.get(f"{BASE}/api/me")
    check("a verified email links to the existing account", me.status == 200
          and me.json().get("email") == "ann@example.com" and count(conn, "users", "email", "ann@example.com") == 1,
          f"{me.status} {me.text()}")
    newcomer = Browser()
    sign_in_with_google(newcomer, "newcomer@example.com")
    check("a new email creates the user", newcomer.get(f"{BASE}/api/me").json().get("name") == "Ann", "")
    replayed = linked.follow(callback)
    check("a replayed callback is 400", replayed.status == 400, f"{replayed.status}")
    stranger = Browser()
    started = Browser().get(f"{BASE}/auth/google")
    stolen = stranger.follow(visit(started.headers.get("location", "")).headers.get("location", ""))
    check("a callback without the browser's state cookie is 400", stolen.status == 400, f"{stolen.status}")
    provider.sign_with_impostor = True
    forged, _ = sign_in_with_google(Browser(), "mallory@example.com")
    provider.sign_with_impostor = False
    check("an id_token signed by another key is 400", forged.status == 400
          and count(conn, "users", "email", "mallory@example.com") == 0, f"{forged.status}")
    provider.email_verified = False
    unverified, _ = sign_in_with_google(Browser(), "unverified@example.com")
    provider.email_verified = True
    check("an unverified email is 400", unverified.status == 400, f"{unverified.status}")
    browser = Browser()
    started = browser.get(f"{BASE}/auth/google")
    callback = visit(started.headers.get("location", "")).headers.get("location", "")
    refused = browser.follow(callback.replace("code=", "code=bogus"))
    check("a code the provider refuses is 502", refused.status == 502, f"{refused.status}")


def test_purge(conn: bu.Conn):
    section("The purge schedule's procedure deletes what expired")
    purged = conn.send({"type": "CALL_PROCEDURE", "projectName": PROJECT, "procedureName": "purgeExpired",
                        "args": {}})
    check("purgeExpired reports a count per collection",
          set((purged.get("result") or {}).keys()) == {"sessions", "resets", "attempts", "oauthStates"},
          f"{purged}")


def main():
    bu.banner("examples/ test suite")
    bu.require_jar()
    if bu.port_open() or HTTP.port_open():
        print(f"port {PORT} or {HTTP_PORT} is already in use", file=sys.stderr)
        sys.exit(1)
    work_dir = tempfile.mkdtemp(prefix="mpp-examples-test-")
    log_path = os.path.join(work_dir, "server.out")
    proc = None
    provider = OidcProvider(lambda: int(time.time()))
    try:
        bu.write_config(work_dir, PORT, httpPort=HTTP_PORT, scriptFetchAllowlist=HOST)
        proc = bu.start_server(work_dir, log_path)
        with bu.Conn.authenticated() as conn:
            test_push_and_configure(conn, work_dir, provider)
            test_signup_sessions_and_logout(conn)
            test_concurrent_signups(conn)
            test_login_throttling(conn)
            test_password_reset(provider)
            test_google_sign_in(conn, provider)
            test_purge(conn)
    except Exception as exc:  # noqa: BLE001
        print(f"\nunexpected failure: {exc}", file=sys.stderr)
        bu.dump_log(log_path)
        bu.record_failure()
    finally:
        bu.stop_server(proc)
        provider.stop()

    bu.summary(on_failure=lambda: bu.dump_log(log_path))


if __name__ == "__main__":
    main()
