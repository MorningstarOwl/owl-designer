#!/usr/bin/env python3
"""Lets the personal Nyx into your Gmail. You sign in to Google in your own browser, once for each account; this never sees a password.

    gmail-connect.py --name Grace client1.json [client2.json ...]     files downloaded from Google, one "Desktop app" client per account
    gmail-connect.py --push                                          puts the finished file in Downloads on the phone in $ANDROID_SERIAL

She gets two rights: reading (gmail.readonly) and sending (gmail.send). The finished file holds a pass for each account and the key her
mail travels to WiseOwl's model under. It is readable only by you, and --push deletes it here once it is on the phone.
"""
import argparse, base64, hashlib, http.server, json, os, secrets, subprocess, sys, time, urllib.error, urllib.parse, urllib.request, webbrowser

DIR = os.path.expanduser("~/.config/nyx-phone/")
OUT, KEY = DIR + "nyx-gmail.json", DIR + "mail.key"
SCOPES = ["https://www.googleapis.com/auth/gmail.readonly", "https://www.googleapis.com/auth/gmail.send"]
AUTH, TOKEN, API = "https://accounts.google.com/o/oauth2/v2/auth", "https://oauth2.googleapis.com/token", "https://gmail.googleapis.com/gmail/v1/users/me/profile"


def private(path, text):
    f = os.open(path + ".new", os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
    with os.fdopen(f, "w") as w:
        w.write(text)
    os.replace(path + ".new", path)


def call(url, form=None, token=None):
    r = urllib.request.Request(url, urllib.parse.urlencode(form).encode() if form else None, {"Authorization": "Bearer " + token} if token else {})
    with urllib.request.urlopen(r, timeout=20) as f:
        return json.load(f)


def sign_in(client, wait=600):
    """Google's sign-in for desktop apps: the browser comes back to this computer with a code (RFC 8252, PKCE)."""
    state, verifier, got = secrets.token_urlsafe(24), secrets.token_urlsafe(64), {}

    class Back(http.server.BaseHTTPRequestHandler):
        def do_GET(self):
            q = dict(urllib.parse.parse_qsl(urllib.parse.urlparse(self.path).query))
            ours = secrets.compare_digest(q.get("state", ""), state) and ("code" in q or "error" in q)
            if ours:
                got.update(q)
            self.send_response(200 if ours else 404)
            self.send_header("Content-Type", "text/html; charset=utf-8")
            self.end_headers()
            self.wfile.write(("<h2>" + ("Done. You can close this tab." if "code" in q else "Google didn't let her in. You can close this tab.") + "</h2>").encode() if ours else b"")

        def log_message(self, *a):
            pass

    s = http.server.HTTPServer(("127.0.0.1", 0), Back)
    s.timeout = 1
    home = f"http://127.0.0.1:{s.server_port}"
    url = AUTH + "?" + urllib.parse.urlencode({
        "client_id": client["client_id"], "redirect_uri": home, "response_type": "code", "scope": " ".join(SCOPES), "state": state, "access_type": "offline", "prompt": "consent",
        "code_challenge": base64.urlsafe_b64encode(hashlib.sha256(verifier.encode()).digest()).decode().rstrip("="), "code_challenge_method": "S256"})
    print("Opening Google in your browser. Sign in with the account this file was made in.", flush=True)
    if not webbrowser.open(url):
        print("Open this yourself:\n" + url, flush=True)
    for _ in range(wait):
        s.handle_request()
        if got:
            break
    s.server_close()
    if "code" not in got:
        sys.exit("Google said: " + got.get("error", "nothing in ten minutes") + ". Nothing was saved for this account.")
    t = call(TOKEN, {"code": got["code"], "client_id": client["client_id"], "client_secret": client["client_secret"], "redirect_uri": home, "grant_type": "authorization_code", "code_verifier": verifier})
    if set(SCOPES) - set(t.get("scope", "").split()):
        sys.exit("One of the two boxes wasn't ticked, so she couldn't read or couldn't send. Run this again and tick both.")
    if "refresh_token" not in t:
        sys.exit("Google gave no lasting pass. Run this again.")
    address = None
    for n in range(60):                                   # a pass is good for an hour: wait for the switch rather than ask for another sign-in
        try:
            address = call(API, token=t["access_token"])["emailAddress"]
            break
        except urllib.error.HTTPError as e:
            why = e.read().decode(errors="replace")
            if e.code != 403 or not ("SERVICE_DISABLED" in why or "accessNotConfigured" in why):
                sys.exit(f"Gmail answered {e.code}. Nothing was saved for this account.")
            if n == 0:
                print("Signed in, but the Gmail API is still off for this project. Turn it on here; this waits ten minutes:\n"
                      "https://console.cloud.google.com/apis/library/gmail.googleapis.com?project=" + client.get("project_id", ""), flush=True)
            time.sleep(10)
    if not address:
        sys.exit("The Gmail API is still off. Nothing was saved for this account.")
    return {"address": address, "client_id": client["client_id"], "client_secret": client["client_secret"], "refresh_token": t["refresh_token"]}


def main():
    a = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    a.add_argument("clients", nargs="*")
    a.add_argument("--name", help="how you sign your emails")
    a.add_argument("--push", action="store_true")
    o = a.parse_args()
    os.umask(0o077)
    os.makedirs(DIR, exist_ok=True)
    have = json.load(open(OUT)) if os.path.exists(OUT) else {"accounts": []}
    if not os.path.exists(KEY):
        private(KEY, base64.b64encode(os.urandom(32)).decode())
    have["mail_key"] = open(KEY).read().strip()
    have["name"] = o.name or have.get("name", "")
    for f in o.clients:
        c = json.load(open(f)).get("installed")
        if not c or not c.get("client_secret"):
            sys.exit(f"{os.path.basename(f)} isn't a \"Desktop app\" client file.")
        if any(x["client_id"] == c["client_id"] for x in have["accounts"]):
            print("already signed in:", next(x["address"] for x in have["accounts"] if x["client_id"] == c["client_id"]))
            continue
        x = sign_in(c)
        have["accounts"] = [y for y in have["accounts"] if y["address"] != x["address"]] + [x]
        private(OUT, json.dumps(have))
        print("signed in:", x["address"], flush=True)
    if o.push:
        if not have["accounts"]:
            sys.exit("No account is signed in yet.")
        serial = os.environ.get("ANDROID_SERIAL") or sys.exit("Set ANDROID_SERIAL to the phone.")
        private(OUT, json.dumps(have))
        subprocess.run([os.path.expanduser("~/Android/Sdk/platform-tools/adb"), "-s", serial, "push", OUT, "/sdcard/Download/nyx-gmail.json"], check=True, stdout=subprocess.DEVNULL)
        os.remove(OUT)
        print("nyx-gmail.json is in Downloads on the phone, and gone from here.")


main()
