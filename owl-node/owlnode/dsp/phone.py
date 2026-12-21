"""The phone's HTTP API as the hub sees it: make her say something, and ask whether she is there.

The phone runs its own server (nyx-phone, `ApiServer`, port 8370) and its announcement has a **token of its own** — the
phone's design: that token can make her speak and nothing else, so the hub holds that one and not the admin token that
installs APKs. The token lives in a file on the hub (0600, one line); it is read once, never logged, and never appears in
an error message (a message that carries a secret ends up in a log and then in a screenshot).

`POST /announce {"message": "..."}` (at most 300 characters on the phone's side) is the whole surface used here;
`GET /health` is open and answers build, battery and uptime, so the designer can say "the phone is here" without a token.
"""
from __future__ import annotations

import json
import os
import stat
import urllib.error
import urllib.request

MAX_TEXT = 300          # the phone refuses more; refusing it here keeps the failure where the sentence was written
TIMEOUT_S = 10


class PhoneError(Exception):
    """Something went wrong that is safe to show (never the token)."""


class Phone:
    def __init__(self, address, token_file=None, log=print):
        a = str(address or "").strip().rstrip("/")
        if a and "://" not in a:
            a = "http://" + a
        self.address = a
        self.token_file = str(token_file or "").strip() or None
        self.log = log
        self._tok = None

    # ------------------------------------------------------------------ plumbing
    def _token(self):
        if self._tok is not None:
            return self._tok
        if not self.token_file:
            raise PhoneError("no announce token file is set for this phone (the phone's POST /announce needs its own "
                             "token: put it in the file this block names, one line, chmod 600)")
        try:
            st = os.stat(self.token_file)
        except OSError:
            raise PhoneError(f"the announce token file {self.token_file} is not there (readable by the engine's user)")
        if st.st_mode & (stat.S_IRWXG | stat.S_IRWXO):
            self.log(f"phone: {self.token_file} is readable by more than its owner (chmod 600 {self.token_file})")
        try:
            with open(self.token_file, "r") as f:
                tok = f.read().strip()
        except OSError:
            raise PhoneError(f"the announce token file {self.token_file} cannot be read")
        if not tok:
            raise PhoneError(f"the announce token file {self.token_file} is empty")
        self._tok = tok
        return tok

    def _call(self, path, body=None, token=None, timeout=TIMEOUT_S):
        if not self.address:
            raise PhoneError("this block has no address — set the phone's address (host:port of its API)")
        data = None if body is None else json.dumps(body).encode()
        req = urllib.request.Request(self.address + path, data=data, method="POST" if data else "GET",
                                     headers={"Content-Type": "application/json"})
        if token:
            req.add_header("Authorization", "Bearer " + token)
        try:
            with urllib.request.urlopen(req, timeout=timeout) as r:
                raw = r.read()
                return r.status, (json.loads(raw) if raw else {})
        except urllib.error.HTTPError as e:
            try:
                detail = json.loads(e.read() or b"{}").get("error") or ""
            except ValueError:
                detail = ""
            if e.code == 401:
                raise PhoneError("the phone refused the announce token (401): the file does not hold the token this "
                                 "APK was built with")
            raise PhoneError(f"the phone said {e.code}" + (f": {detail}" if detail else ""))
        except (urllib.error.URLError, OSError) as e:
            raise PhoneError(f"the phone is not reachable at {self.address}: {getattr(e, 'reason', e)}")

    # ------------------------------------------------------------------ the two calls
    def health(self):
        """The phone's open facts (build, battery, uptime), or None when it does not answer."""
        try:
            _code, body = self._call("/health", timeout=4)
            return body
        except PhoneError:
            return None

    def announce(self, text):
        """Make her say it. Returns the phone's own answer ({"queued": ...} or a caption fallback)."""
        msg = " ".join(str(text or "").split())
        if not msg:
            raise PhoneError("nothing to say")
        if len(msg) > MAX_TEXT:
            raise PhoneError(f"that is {len(msg)} characters; the phone says at most {MAX_TEXT}")
        code, body = self._call("/announce", {"message": msg}, token=self._token())
        if code not in (200, 202):
            raise PhoneError(f"the phone answered {code}")
        self.log(f"phone {self.address}: announcing {len(msg)} characters")
        return body
