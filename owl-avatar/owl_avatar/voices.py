"""Which voice she speaks with, chosen on the menu's Voice page (menu.py).

Home Assistant holds the choice: the voice of the assistant (pipeline) that speaks through the text-to-speech engine
OWL_AVATAR_TTS (default tts.nyx). So the same setting shows under Settings > Voice assistants there, whatever changes it. The list
is that engine's. A choice also goes to the hub, for the line a finished timer is announced with, and she says a few words in the
new voice. Changing an assistant needs an administrator's token (OWL_AVATAR_HA_TOKEN); with a lesser one the page says so.

Home Assistant has this only on its websocket, and this screen's Python only the standard library, so there is a small client here.
"""
import base64, json, os, socket, ssl, struct, threading, time, urllib.request
from urllib.parse import urlsplit

HELLO = "This is how I sound now."
FIELDS = ("conversation_engine", "conversation_language", "language", "name", "stt_engine", "stt_language", "tts_engine", "tts_language",
          "tts_voice", "wake_word_entity", "wake_word_id", "prefer_local_intents")


class HaSocket:
    """One conversation with Home Assistant's websocket: `with HaSocket(url, token) as h: h.ask("auth/current_user")`."""

    def __init__(self, url, token, timeout=8):
        u = urlsplit(url)
        self.host, self.port = u.hostname, u.port or (443 if u.scheme == "https" else 80)
        self.tls, self.token, self.timeout, self.n = u.scheme == "https", token, timeout, 0

    def __enter__(self):
        s = socket.create_connection((self.host, self.port), timeout=self.timeout)
        try:
            self.s = ssl.create_default_context().wrap_socket(s, server_hostname=self.host) if self.tls else s
            self.s.sendall((f"GET /api/websocket HTTP/1.1\r\nHost: {self.host}:{self.port}\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                            f"Sec-WebSocket-Key: {base64.b64encode(os.urandom(16)).decode()}\r\nSec-WebSocket-Version: 13\r\n\r\n").encode())
            self.f = self.s.makefile("rb")
            if b" 101 " not in self.f.readline():
                raise OSError("Home Assistant has no websocket there")
            while self.f.readline().strip():
                pass
            self._read()                                                 # auth_required
            self._send({"type": "auth", "access_token": self.token})
            if self._read().get("type") != "auth_ok":
                raise PermissionError("Home Assistant doesn't know this token")
        except BaseException:
            s.close()
            raise
        return self

    def __exit__(self, *_):
        self.s.close()

    def _frame(self, op, data):
        n, mask = len(data), os.urandom(4)
        head = bytes([0x80 | op]) + (bytes([0x80 | n]) if n < 126 else bytes([0xFE]) + struct.pack(">H", n) if n < 65536
                                     else bytes([0xFF]) + struct.pack(">Q", n))
        self.s.sendall(head + mask + bytes(b ^ mask[i & 3] for i, b in enumerate(data)))

    def _send(self, msg):
        self._frame(1, json.dumps(msg).encode())

    def _exact(self, n):
        b = self.f.read(n)
        if len(b) < n:
            raise OSError("Home Assistant hung up")
        return b

    def _read(self):
        whole = b""
        while True:
            a, b = self._exact(2)
            n = b & 0x7F
            n = struct.unpack(">H", self._exact(2))[0] if n == 126 else struct.unpack(">Q", self._exact(8))[0] if n == 127 else n
            data, op = self._exact(n), a & 15
            if op == 8:
                raise OSError("Home Assistant hung up")
            if op == 9:
                self._frame(10, data)
            elif op in (0, 1, 2):
                whole += data
                if a & 0x80:
                    return json.loads(whole)

    def ask(self, kind, **more):
        self.n += 1
        self._send({"id": self.n, "type": kind, **more})
        while True:
            m = self._read()
            if m.get("id") == self.n and m.get("type") == "result":
                if m.get("success"):
                    return m.get("result")
                e = m.get("error") or {}
                if e.get("code") == "unauthorized":
                    raise PermissionError("this screen's token isn't an administrator's")
                raise OSError(e.get("message") or e.get("code") or "Home Assistant refused")


def title(name):
    """("Cute", "soft and lively") from "Cute (soft and lively)"."""
    a, _, b = (name or "").partition(" (")
    return a, b.rstrip(")")


class Voices:
    """The list and the choice, fetched and changed in threads of their own: drawing never waits."""

    def __init__(self, url, token, engine="tts.nyx", hub="127.0.0.1:8362", device="", log=print):
        self.url, self.token, self.engine, self.hub, self.device, self.log = (url or "").rstrip("/"), token or "", engine, hub, device, log
        self.lock, self.busy = threading.Lock(), threading.Lock()
        self.data = {"ok": None, "voices": [], "chosen": None, "wanted": None, "note": ""}

    def available(self):
        return bool(self.url and self.token and self.engine)

    def snapshot(self):
        with self.lock:
            return dict(self.data)

    def _set(self, **kw):
        with self.lock:
            self.data.update(kw)

    def _mine(self, h):
        p = next((p for p in h.ask("assist_pipeline/pipeline/list")["pipelines"] if p.get("tts_engine") == self.engine), None)
        if p is None:
            raise OSError(f"no voice assistant speaks with {self.engine}")
        return p

    def refresh(self):
        threading.Thread(target=self._refresh, daemon=True, name="voices").start()

    def _refresh(self):
        try:
            with HaSocket(self.url, self.token) as h:
                p = self._mine(h)
                got = h.ask("tts/engine/voices", engine_id=self.engine, language=p.get("tts_language") or p.get("language"))["voices"] or []
            self._set(ok=True, voices=[(v["voice_id"], *title(v.get("name"))) for v in got], chosen=p.get("tts_voice"))
        except (OSError, ValueError, KeyError, TypeError) as e:
            self._set(ok=False)
            self.log(f"voice: no list ({type(e).__name__}: {e})")

    def choose(self, voice):
        if self.busy.acquire(blocking=False):                             # one change at a time
            self._set(wanted=voice, note="")
            threading.Thread(target=self._choose, args=(voice,), daemon=True, name="voice-choice").start()

    def _choose(self, voice):
        try:
            with HaSocket(self.url, self.token) as h:
                p = self._mine(h)
                known = {v[0] for v in self.snapshot()["voices"]}
                if voice not in known:
                    raise OSError("she doesn't have that voice")
                if p.get("tts_voice") != voice:
                    h.ask("assist_pipeline/pipeline/update", pipeline_id=p["id"], **{k: p.get(k) for k in FIELDS} | {"tts_voice": voice})
            self._set(ok=True, chosen=voice)
            self.log(f"voice: {voice}")
        except PermissionError as e:
            self._set(note="Home Assistant doesn't let this screen change it.")
            self.log(f"voice: not changed ({e})")
            return
        except (OSError, ValueError, KeyError, TypeError) as e:
            self._set(note="That didn't work. Try again in a moment.")
            self.log(f"voice: not changed ({type(e).__name__}: {e})")
            return
        finally:
            self._set(wanted=None)
            self.busy.release()
        for what, do in (("the timer's line", lambda: self._timer(voice, known)), ("a few words", self._hello)):
            try:
                do()
            except (OSError, ValueError) as e:
                self.log(f"voice: {what}: {type(e).__name__}: {e}")

    def _post(self, url, body, token=None):
        r = urllib.request.Request(url, data=json.dumps(body).encode(), method="POST",
                                   headers={"Content-Type": "application/json", **({"Authorization": f"Bearer {token}"} if token else {})})
        with urllib.request.urlopen(r, timeout=20) as a:
            return a.read()

    def _timer(self, voice, known):
        """The hub's spoken line for a finished timer, if it is one of these voices that says it."""
        with urllib.request.urlopen(f"http://{self.hub}/api/dsp/voice", timeout=5) as a:
            now = (json.load(a).get("timer_alarm") or {}).get("tts_voice")
        if now in known and now != voice:
            self._post(f"http://{self.hub}/api/dsp/voice/timer-alarm", {"tts_voice": voice, "source": "her screen"})

    def _hello(self):
        if self.device:
            self._post(f"{self.url}/api/services/assist_satellite/announce", {"device_id": self.device, "message": HELLO, "preannounce": False}, self.token)
