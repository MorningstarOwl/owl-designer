"""The face as a client of the design: what she should be, asked of the hub, not read from an env file.

The design owns the face. Its block (`face`, engine `client`) names the Nyx the screen belongs to; the engine answers
`POST /api/dsp/client` with that assistant's satellite identity, its room and port, plus the block's own parameters
(alarm block, mood entity). The face uses those instead of `OWL_AVATAR_SATELLITE` / `OWL_AVATAR_ALARM_BLOCK`, and keeps
asking every 30 s: the call is also its heartbeat, so the designer can show the screen as present.

Nothing here is fatal. With no block configured, an unreachable hub or a block that has gone, the face keeps whatever it
was given on the command line / in its env file and says so in the log — a screen that cannot ask is still a screen.
"""
import json
import socket
import threading
import time
import urllib.error
import urllib.request

BEAT_S = 30.0


class DesignLink(threading.Thread):
    def __init__(self, engine, block, app="owl-avatar", log=print):
        super().__init__(daemon=True, name="design-link")
        self.engine, self.block, self.app, self.log = engine, block, app, log
        self.view = None                 # the last answer (dict), None until one arrives
        self.error = None
        self._stop = False

    def _url(self):
        return f"http://{self.engine}/api/dsp/client"

    def ask(self, timeout=4.0):
        """One round trip. Returns the answer, or None with self.error set (never raises)."""
        body = json.dumps({"block": self.block, "app": self.app, "host": socket.gethostname()}).encode()
        req = urllib.request.Request(self._url(), data=body, method="POST",
                                     headers={"Content-Type": "application/json"})
        try:
            with urllib.request.urlopen(req, timeout=timeout) as r:
                self.view = json.loads(r.read() or b"{}")
                self.error = None
                return self.view
        except urllib.error.HTTPError as e:
            try:
                self.error = json.loads(e.read() or b"{}").get("error") or f"HTTP {e.code}"
            except ValueError:
                self.error = f"HTTP {e.code}"
        except (urllib.error.URLError, OSError) as e:
            self.error = str(getattr(e, "reason", e))
        return None

    def wait(self, seconds=6.0):
        """Ask until an answer arrives or `seconds` is up (the engine may still be starting)."""
        until = time.monotonic() + seconds
        while time.monotonic() < until:
            if self.ask():
                return self.view
            time.sleep(1.0)
        return None

    def run(self):
        while not self._stop:
            for _ in range(int(BEAT_S)):
                if self._stop:
                    return
                time.sleep(1.0)
            before = json.dumps(self.view, sort_keys=True) if self.view else None
            v = self.ask()
            if v and json.dumps(v, sort_keys=True) != before:
                self.log(f"design: {self.block} now follows {v.get('nyx')} "
                         f"({v.get('area') or 'no room'}), alarm block {v.get('params', {}).get('alarm_block')!r}")

    def stop(self):
        self._stop = True


def apply(view, satellite="", alarm_block="alarm1", mood_entity=""):
    """What the face should use: the design's answer where it has one, the caller's values otherwise."""
    if not view:
        return satellite, alarm_block, mood_entity
    p = view.get("params") or {}
    return (view.get("satellite") or satellite,
            str(p.get("alarm_block") or alarm_block),
            str(p.get("mood_entity") or mood_entity))
