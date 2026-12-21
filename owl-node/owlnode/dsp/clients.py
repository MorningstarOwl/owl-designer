"""Software clients of the design: programs that run somewhere and belong to a block.

A block of engine `client` is not audio and not a process on the hub — it is a *thing* in the design (today the face on
parliament's screen) that asks the engine what it should be. The client POSTs `/api/dsp/client` with its block id: it gets
back the block's parameters plus the Nyx it follows (that block's satellite identity, room and port), and it keeps
posting so the designer can show it as present. Nothing here is authoritative: the design is, and a client that is not
beating is simply absent (`stale`), never wrong.

Kept in memory on purpose: a restart of the engine must not resurrect a face that is not running, and the clients
re-beat within half a minute anyway.
"""
from __future__ import annotations

import threading
import time

STALE_S = 90          # three missed beats (the clients beat every 30 s)


class Clients:
    def __init__(self, log=print):
        self._c: dict[str, dict] = {}
        self._lock = threading.Lock()
        self.log = log

    def beat(self, block: str, host: str | None = None, app: str | None = None) -> dict:
        """Record that `block`'s client is alive. Returns its entry."""
        now = time.time()
        with self._lock:
            e = self._c.get(block) or {"block": block, "first": now}
            if app and e.get("app") and app != e["app"]:
                self.log(f"client {block}: {e['app']} -> {app}")
            e.update({"seen": now, "host": host or e.get("host"), "app": app or e.get("app")})
            self._c[block] = e
            return dict(e)

    def status(self) -> list[dict]:
        now = time.time()
        with self._lock:
            out = []
            for e in self._c.values():
                age = now - e["seen"]
                out.append({"block": e["block"], "app": e.get("app"), "host": e.get("host"),
                            "age_s": round(age), "stale": age > STALE_S})
        return sorted(out, key=lambda c: c["block"])
