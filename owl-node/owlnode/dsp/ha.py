"""Home Assistant's rooms, for the designer: a Nyx's area should be chosen from the house's list, not typed.

The engine talks to Home Assistant in one direction only — HA connects to the Wyoming port — so nothing here is needed
for voice. This is for the designer: `GET /api/dsp/ha/areas` answers with the areas Home Assistant holds, so the Room
field of a Nyx is a list of the rooms that exist instead of a spelling test. A typo in that field is the one mistake that
silently breaks location: she is a room nobody is in.

`Home` is the one thing that acts: tv.py turns a TV on and picks its input with it, for a Screen block that names its TV.

The token comes from `OWL_HA_TOKEN` (a long-lived token). Absent, the endpoint says so in one line and
the designer falls back to free text — a screen with no list is still a screen.
"""
from __future__ import annotations

import json
import os
import threading
import time
import urllib.error
import urllib.request

CACHE_S = 60.0
TIMEOUT_S = 5.0

# Home Assistant's area registry has no REST endpoint (`/api/areas` is a 404 — registries are WebSocket-only), but a
# template can read it, and /api/template is REST. Tab-separated because an area name cannot contain a tab.
AREA_TEMPLATE = "{% for a in areas() %}{{ a }}\t{{ area_name(a) }}\n{% endfor %}"


class HaError(Exception):
    """A message safe to show: it never carries the token."""


class Home:
    """One entity's state, and one service call, over REST."""

    def __init__(self, url=None, token=None):
        self.url = (url or os.environ.get("OWL_HA_URL") or "").rstrip("/")
        self.token = token if token is not None else (os.environ.get("OWL_HA_TOKEN") or "")

    def _ask(self, path, body=None):
        if not self.url or not self.token:
            raise HaError("no Home Assistant address or token on the hub (OWL_HA_URL, OWL_HA_TOKEN)")
        req = urllib.request.Request(self.url + path, data=None if body is None else json.dumps(body).encode(),
                                     headers={"Authorization": "Bearer " + self.token, "Content-Type": "application/json"})
        try:
            with urllib.request.urlopen(req, timeout=15 if body is not None else TIMEOUT_S) as r:
                return json.loads(r.read() or b"null")
        except urllib.error.HTTPError as e:
            raise HaError(f"Home Assistant said {e.code} for {path}")
        except (urllib.error.URLError, OSError, ValueError) as e:
            raise HaError(f"Home Assistant is not reachable at {self.url}: {getattr(e, 'reason', e)}")

    def state(self, entity):
        return self._ask("/api/states/" + entity)

    def tvs(self):
        """[{entity, name, state, inputs}]: the TVs, those that say which inputs they have first."""
        out = []
        for s in self._ask("/api/states") or []:
            a, e = s.get("attributes") or {}, str(s.get("entity_id"))
            if e.startswith("media_player.") and a.get("device_class") == "tv":
                out.append({"entity": e, "name": str(a.get("friendly_name") or e), "state": s.get("state"),
                            "inputs": [x for x in a.get("source_list") or [] if isinstance(x, str) and 0 < len(x) <= 60]})
        return sorted(out, key=lambda t: (not t["inputs"], t["name"].lower()))

    def call(self, domain, service, data):
        self._ask(f"/api/services/{domain}/{service}", data)


class Areas:
    """Home Assistant's area list, remembered for a minute (an area changes when someone renames a room, not per click)."""

    def __init__(self, url=None, token=None, log=print):
        self.url = (url or os.environ.get("OWL_HA_URL") or "").rstrip("/")
        self.token = token if token is not None else (os.environ.get("OWL_HA_TOKEN") or "")
        self.log = log
        self._lock = threading.Lock()
        self._at = 0.0
        self._areas = None

    def configured(self):
        return bool(self.url and self.token)

    def _fetch(self):
        if not self.url:
            raise HaError("no Home Assistant address (OWL_HA_URL)")
        if not self.token:
            raise HaError("no Home Assistant token (OWL_HA_TOKEN): the room list needs one")
        body = json.dumps({"template": AREA_TEMPLATE}).encode()
        req = urllib.request.Request(self.url + "/api/template", data=body, method="POST",
                                     headers={"Authorization": "Bearer " + self.token,
                                              "Content-Type": "application/json"})
        try:
            with urllib.request.urlopen(req, timeout=TIMEOUT_S) as r:
                text = (r.read() or b"").decode("utf-8", "replace")
        except urllib.error.HTTPError as e:
            if e.code in (401, 403):
                raise HaError("Home Assistant refused the token (401/403): is OWL_HA_TOKEN still valid?")
            raise HaError(f"Home Assistant said {e.code} for /api/template")
        except (urllib.error.URLError, OSError) as e:
            raise HaError(f"Home Assistant is not reachable at {self.url}: {getattr(e, 'reason', e)}")
        out = []
        for line in text.splitlines():
            area_id, _, name = line.partition("\t")
            area_id, name = area_id.strip(), name.strip()
            if area_id and name:
                out.append({"area_id": area_id, "name": name, "floor_id": None})
        if not out and text.strip():
            raise HaError("Home Assistant's area template answered something unreadable")
        out.sort(key=lambda x: str(x["name"]).lower())
        return out

    def get(self, fresh=False):
        """The areas, sorted by name. Raises HaError when they cannot be had (and keeps no stale lie)."""
        with self._lock:
            if not fresh and self._areas is not None and time.time() - self._at < CACHE_S:
                return self._areas, True
            areas = self._fetch()          # a failure leaves the previous list in place, but is reported
            self._areas = areas
            self._at = time.time()
            return areas, False
