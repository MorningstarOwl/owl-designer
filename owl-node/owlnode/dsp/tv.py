"""What each TV shows, on the hub: heard from every Screen block's process (screen.Said), for Home Assistant's "on now" sensors, and to turn
the TV itself on and to the right input, through Home Assistant, when something is cast to it or chosen for it.

A Screen names its TV as Home Assistant does (`tv`, `tv_input`). Only a change turns a TV on: not a restart of the hub or of a node that
finds a cast going on, and not the resting picture coming back."""
import threading, time

from . import hdmi
from . import screen as V
from .ha import HaError

WAKE_S, RETRY_S = 45, 2          # how long a TV may take to answer; how often it is asked


class Screens(threading.Thread):
    def __init__(self, dep, types, ha, log=print, on_change=lambda bid: None, follow=V.Follow, port=lambda host: None):
        super().__init__(daemon=True, name="screens")
        self.dep, self.types, self.ha, self.log, self.on_change, self.follow = dep, types, ha, log, on_change, follow
        self.port = port                                             # host -> the TV input its HDMI cable is in (hdmi.py), None = not known
        self.now, self.on, self.halt = {}, {}, threading.Event()     # now: block: (address, Follow); on: block: the last thing heard
        self.waking, self.lock = {}, threading.Lock()                # TV: the input it is being brought to

    def run(self):
        while not self.halt.is_set():
            self.sync()
            self.halt.wait(2)

    def stop(self):
        self.halt.set()
        for _, f in self.now.values():
            f.stop()

    def sync(self):
        """One Follow for each Screen of the deployed design."""
        want = dict(getattr(self.dep.desired, "screens", None) or {}) if self.dep.desired else {}
        for bid in [b for b, (a, _) in self.now.items() if want.get(b) != a]:
            self.now.pop(bid)[1].stop()
            self.on.pop(bid, None)
        for bid, address in want.items():
            if bid not in self.now and address:
                f = self.follow(address, on_change=lambda d, b=bid: self.heard(b, d))
                self.now[bid] = address, f
                f.start()

    def block(self, bid):
        return next((b for b in (self.dep.design or {}).get("blocks") or [] if b["id"] == bid), None)

    def heard(self, bid, d):
        before = self.on.get(bid)
        if d is not None:                           # silent for a while: remember what it was, or a cast would count as new afterwards
            self.on[bid] = d
            if d["how"] == "cast" and before and (before["how"] != "cast" or before["on"] != d["on"]):
                self.wake(bid)
        self.on_change(bid)

    def last(self, bid):
        """What this Screen's machine says now: {on, how, and from newer nodes hdmi, trouble}; None while it is silent."""
        _, f = self.now.get(bid) or (None, None)
        return f.now if f else None

    def listing(self):
        """{block: {label, on: the name people know it by, or None while it is not known, how}}"""
        out = {}
        for bid in list(getattr(self.dep.desired, "screens", None) or {}) if self.dep.desired else []:
            b, d = self.block(bid), self.last(bid)
            if b:
                names = {**dict(V.choices(self.dep.design, self.types, b, "show")), **dict(V.choices(self.dep.design, self.types, b, "rest"))}
                out[bid] = {"label": b.get("label") or "Screen", "on": names.get(d["on"], d["on"]) if d else None, "how": d["how"] if d else None}
        return out

    # ---------------------------------------------------------------- the TV itself
    def wake(self, bid):
        """Turn the block's TV on and to its input, if it has one set and may."""
        b = self.block(bid)
        p = self.types["screen"].coerce(b.get("params")) if b else {}
        if not p.get("tv") or not p.get("tv_on"):
            return
        with self.lock:
            busy, self.waking[p["tv"]] = p["tv"] in self.waking, (p["tv_input"], self.port(b.get("host")))
        if not busy:
            threading.Thread(target=self.bring, args=(p["tv"],), daemon=True).start()

    @staticmethod
    def input(state, name, port):
        """The TV's input to choose: the one the design names, unless the TV has no input of that name (any more) and the cable says which it is."""
        inputs = (state.get("attributes") or {}).get("source_list") or []
        return name if name in inputs or not inputs else hdmi.match_input(inputs, port) or name

    def bring(self, tv):
        source = ""
        try:
            end, told_on, tries = time.monotonic() + WAKE_S, False, 0
            while time.monotonic() < end:
                s = self.ha.state(tv)
                source = self.input(s, *self.waking[tv])
                if s["state"] in ("off", "standby", "unavailable", "unknown"):
                    if not told_on:
                        self.log(f"{tv}: turning it on")
                        self.ha.call("media_player", "turn_on", {"entity_id": tv})
                        told_on = True
                elif not source or (s.get("attributes") or {}).get("source") == source:
                    return
                elif tries < 5:
                    self.log(f"{tv}: input {source}")
                    self.ha.call("media_player", "select_source", {"entity_id": tv, "source": source})
                    tries += 1
                if self.halt.wait(RETRY_S):
                    return
            self.log(f"{tv}: not on {source or 'yet'} after {WAKE_S} s; is it the name Home Assistant uses?")
        except HaError as e:
            self.log(f"{tv}: {e}")
        finally:
            with self.lock:
                self.waking.pop(tv, None)
