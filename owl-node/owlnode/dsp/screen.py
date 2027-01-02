"""Screen block: which program has this machine's HDMI output.

The programs themselves are user services of the machine (owl-node/screen/install.sh puts them there), because they need its desktop,
its GPU and its sound server. This process runs in the dsp container and only starts and stops them, over the user's D-Bus socket
that the container already has for PipeWire. It can touch the units in FIXED and four templates
(COMPUTER, STREAM, POPUP, RELAY) with an instance that unit() has checked, and no others, whatever a design says.

What can be shown: the sources wired into the block's picture inputs (in1..in6: Computer blocks, cameras, and other Screen blocks,
whose picture this one then follows), and what people cast here, a phone's screen or a Jellyfin film. wired() reads the wires out of the design on the hub; choices() names them for people.

  show = Automatic      the resting source is on the screen; a phone's screen or a Jellyfin film takes over for as long as it lasts, and
                        the one that began last wins (the other is ended, not hidden: it would go on sounding)
         <a source>     that one and nothing else (a phone finds this screen only when it is Phone or Automatic, Jellyfin likewise)
         Nothing        the bare desktop

Services are started and stopped when the answer changes, not all the time: stopping one by hand still works. When this process ends,
the picture stays as it is; a restarted one looks at what is playing before it touches anything."""
import argparse, glob, json, os, re, signal, socket, sys, threading, time

from ..config import RUN_DIR
from .cast_audio import announce

RUNTIME = "/run/owl-host-user"
MEDIA_MACHINE, JELLYFIN, PHONE, NOTHING, AUTO = "Media Machine", "Jellyfin", "Phone", "Nothing", "Automatic"
INPUTS = tuple(f"in{n}" for n in range(1, 7))
# "Media Machine" is from before pictures had wires (the first day of this block): the house's own launcher, by name. Designs that still say so
# keep working; with a Computer wired in, it is stopped.
FIXED = {MEDIA_MACHINE: "moonlight-media-machine.service", JELLYFIN: "owl-screen-jellyfin.service", PHONE: "owl-screen-phone.service"}
SHOW, REST = (AUTO, *INPUTS, JELLYFIN, PHONE, NOTHING, MEDIA_MACHINE), (*INPUTS, NOTHING, MEDIA_MACHINE)
# services that take what to show as their instance: "address:lines:pictures a second:Mb/s:app", "address:port:path:latency" (twice), "address"
COMPUTER, STREAM, POPUP, RELAY = (f"owl-screen-{k}" for k in ("computer", "stream", "popup", "relay"))
STATE_PORT, BEAT_S, KEEP_S = 10741, 5, 12           # what is on this screen, for the others; how often it is repeated; how long it counts
ADDRESS, APP = r"[A-Za-z0-9][A-Za-z0-9.-]{0,62}", r"[A-Za-z0-9][A-Za-z0-9 ._+()-]{0,39}"        # computer.yaml has the same
LINES = ("720", "1080", "1440", "2160")
PLAYER = "org.mpris.MediaPlayer2.com.github.iwalton3.jellyfin-mpv-shim"      # how the Jellyfin player says what it is doing
SHOWING = "house.owl.Screen.Phone"                 # a name on the bus for as long as a phone's screen is shown (owl-node/screen/phone.py)
SERVICE, PORT = "_owl-screen._tcp.local.", 10740    # where Phone Nyx looks for a screen, and where phone.py listens
# the resting source comes back this long after the last thing ended: the next episode starts, or the phone is back on the Wi-Fi, within it
HOLD_S = {JELLYFIN: 4.0, PHONE: 1.5}
POLL_S = 0.4


def log(*a):
    print(time.strftime("%H:%M:%S"), "screen:", *a, flush=True)


# ---------------------------------------------------------------- on the hub: a design's wires
def wired(design, types, bid, addr=lambda host: "", nested=False):
    """What is wired into a Screen block's picture inputs, for its process on the TV's machine: [{id: input, name, kind, address, ...}].
    addr(host) = that machine's address, None = the hub's. A camera's link stays on the hub: only the hub's relay of it is named here."""
    blocks = {b.get("id"): b for b in design.get("blocks") or [] if isinstance(b, dict)}
    by_input = {}
    for w in design.get("wires") or []:
        if isinstance(w, dict) and str(w.get("to")).startswith(f"{bid}|"):
            by_input.setdefault(str(w["to"]).split("|", 1)[1], str(w.get("from")).rsplit("|", 1)[0])
    out = []
    for i in INPUTS:
        b = blocks.get(by_input.get(i))
        bt = types.get(b.get("type")) if b else None
        if bt is None or bt.engine not in ("computer", "rtsp", "screen") or nested and bt.engine == "screen":
            continue
        p, s = bt.coerce(b.get("params")), {"id": i, "name": b.get("label") or bt.label}
        if bt.engine == "computer":
            s.update(kind="computer", address=p["address"], lines=p["lines"], fps=p["fps"], mbps=p["mbps"], app=p["app"])
        elif bt.engine == "rtsp":
            s.update(kind="stream", address=addr(None), port=8890, path=f"owl-cam-{b['id']}", latency=min(1000, int(p["latency_ms"])))
        else:
            s.update(kind="screen", address=addr(b.get("host")), sources=wired(design, types, b["id"], addr, nested=True))
        out.append(s)
    return out


def cast_card(design, types, bid):
    """The Nyx cast block whose picture is wired into a Screen (its id), or None: then no phone may cast its screen there."""
    cards = {b.get("id") for b in design.get("blocks") or [] if isinstance(b, dict) and getattr(types.get(b.get("type")), "engine", None) == "cast"}
    return next((s for w in design.get("wires") or [] if isinstance(w, dict) and w.get("to") == f"{bid}|cast"
                 for s, _, port in [str(w.get("from")).rpartition("|")] if s in cards and port == "picture"), None)


def choices(design, types, block, param):
    """[(value, name for people)] of a Screen block's `show`, `rest` or `popup` (cameras only). designer/model.js has the same for the canvas."""
    p = types[block["type"]].coerce(block.get("params"))
    src = wired(design, types, block["id"])
    taken = {AUTO, JELLYFIN, PHONE, NOTHING}
    out = [(AUTO, AUTO)] if param == "show" else []
    for s in src:
        if param == "popup" and s["kind"] != "stream":
            continue
        name = s["name"] if s["name"] not in taken else f"{s['name']} ({s['id']})"
        taken.add(name)
        out.append((s["id"], name))
    if param == "show":
        out += [(v, v) for v, on in ((JELLYFIN, p["jellyfin"]), (PHONE, p["phones"] and cast_card(design, types, block["id"]))) if on]
    out.append((NOTHING, NOTHING))
    if p[param] not in [v for v, _ in out]:
        out.append((p[param], MEDIA_MACHINE if p[param] == MEDIA_MACHINE and MEDIA_MACHINE not in taken else f"{p[param]} (nothing there)"))
    return out


# ---------------------------------------------------------------- on the TV's machine
def template(name, instance):
    return name + "@" + re.sub(r"[^A-Za-z0-9:_.]", lambda m: f"\\x{ord(m[0]):02x}", instance) + ".service"


def unit(src, popup=False):
    """The service that shows a wired source; ValueError when anything in it is not what the designer lets through."""
    if src.get("kind") == "stream":
        a, port, path, ms = str(src["address"]), int(src["port"]), str(src["path"]), int(src["latency"])
        if not re.fullmatch(ADDRESS, a) or not 0 < port < 65536 or not re.fullmatch(r"owl-cam-[a-z0-9_-]{1,64}", path) or not 20 <= ms <= 2000:
            raise ValueError(f"{src.get('name')!r}: not a camera the hub relays")
        return template(POPUP if popup else STREAM, f"{a}:{port}:{path}:{ms}")
    a, app, lines, fps, mbps = str(src["address"]), str(src["app"]), str(src["lines"]), int(src["fps"]), int(src["mbps"])
    if not re.fullmatch(ADDRESS, a) or not re.fullmatch(APP, app) or lines not in LINES or fps not in (30, 60) or not 1 <= mbps <= 100:
        raise ValueError(f"{src.get('name')!r}: no address yet, or not one that can be used")
    return template(COMPUTER, f"{a}:{lines}:{fps}:{mbps}:{app}")


def ask_popup(bid):
    """Tell the Screen process of this machine to show its pop-up; it looks for this file."""
    with open(popup_file(bid), "w"):
        pass


def popup_file(bid):
    if not re.fullmatch(r"[A-Za-z0-9_-]{1,64}", str(bid)):
        raise ValueError(f"not a block: {bid!r}")
    return os.path.join(RUN_DIR, f"screen-{bid}.popup")


class Said:
    """What is on this screen, for whoever connects to tcp/10741: a line of JSON {"on": source, "how": "rest" | "cast" | "chosen"} at once, at
    every change, and every few seconds. Other screens that show the same follow it, and the hub does, for Home Assistant and the TV's power.
    Once Watch has looked, also "hdmi" (is anything plugged in) and "trouble" (why the picture does not arrive, or null)."""

    def __init__(self, port=STATE_PORT):
        self.now, self.more, self.free = None, threading.Condition(), threading.BoundedSemaphore(16)
        self.seen = {}
        self.sock = socket.create_server(("0.0.0.0", port), backlog=8)
        threading.Thread(target=self.serve, daemon=True).start()

    def say(self, on, how):
        with self.more:
            if "trouble" in self.seen:
                self.seen["trouble"] = None         # that was the source before; Watch looks again shortly
            self.now = {"on": on, "how": how, **self.seen}
            self.more.notify_all()

    def report(self, on, hdmi, trouble):
        """What Watch saw while `on` was on the screen."""
        with self.more:
            seen = {"hdmi": hdmi, "trouble": trouble}
            if self.now and self.now["on"] == on and seen != self.seen:
                self.seen = seen
                self.now = dict(self.now, **seen)
                self.more.notify_all()

    def serve(self):
        while True:
            try:
                c, _ = self.sock.accept()
            except OSError:
                return
            if self.free.acquire(blocking=False):
                threading.Thread(target=self.call, args=(c,), daemon=True).start()
            else:
                c.close()

    def call(self, c):
        said = None
        try:
            with c:
                c.settimeout(5)
                while True:
                    with self.more:
                        if self.now is said or self.now is None:
                            self.more.wait(BEAT_S)
                        said = self.now
                    c.sendall((json.dumps(said) if said else "").encode() + b"\n")
        except OSError:
            pass
        finally:
            self.free.release()

    def close(self):
        self.sock.close()


class Follow(threading.Thread):
    """Keeps up with what another machine's Said says. now = its last word, None when it has been silent for a while."""

    def __init__(self, address, port=STATE_PORT, on_change=None):
        super().__init__(daemon=True)
        self.address, self.port, self.on_change, self.now, self.over = address, port, on_change, None, threading.Event()

    def run(self):
        heard = time.monotonic()
        while not self.over.is_set():
            try:
                with socket.create_connection((self.address, self.port), 3) as c, c.makefile("rb") as f:
                    c.settimeout(3 * BEAT_S)
                    while not self.over.is_set():
                        line = f.readline(1000)
                        if not line.endswith(b"\n"):
                            break
                        heard, d = time.monotonic(), json.loads(line) if line.strip() else None
                        if d:
                            d = {"on": str(d["on"]), "how": str(d["how"]),
                                 **({"hdmi": bool(d["hdmi"]), "trouble": str(d["trouble"])[:300] if d.get("trouble") else None} if "hdmi" in d else {})}
                        if d and d != self.now:
                            self.now = d
                            if self.on_change:
                                self.on_change(self.now)
            except (OSError, ValueError, KeyError, TypeError):
                pass
            if self.now and time.monotonic() - heard > KEEP_S:
                self.now = None
                if self.on_change:
                    self.on_change(None)
            self.over.wait(1)

    def stop(self):
        self.over.set()


class Bus:
    """The two things needed from the host user's session bus."""

    def __init__(self, path=RUNTIME + "/bus"):
        import gi
        gi.require_version("Gio", "2.0")
        from gi.repository import Gio, GLib
        self.gio, self.glib, self.addr, self.con = Gio, GLib, f"unix:path={path}", None

    def call(self, name, obj, iface, method, args, reply):
        if self.con is None or self.con.is_closed():
            f = self.gio.DBusConnectionFlags
            self.con = self.gio.DBusConnection.new_for_address_sync(self.addr, f.AUTHENTICATION_CLIENT | f.MESSAGE_BUS_CONNECTION, None, None)
            self.con.set_exit_on_close(False)
        return self.con.call_sync(name, obj, iface, method, args, self.glib.VariantType(reply), self.gio.DBusCallFlags.NO_AUTO_START,
                                  5000, None).unpack()

    def playing(self):
        """The sources that have something to show, or None when the bus did not answer."""
        try:
            on = {PHONE} if self.call("org.freedesktop.DBus", "/org/freedesktop/DBus", "org.freedesktop.DBus", "NameHasOwner",
                                      self.glib.Variant("(s)", (SHOWING,)), "(b)")[0] else set()
            if self.call(PLAYER, "/org/mpris/MediaPlayer2", "org.freedesktop.DBus.Properties", "Get",
                         self.glib.Variant("(ss)", ("org.mpris.MediaPlayer2.Player", "PlaybackStatus")), "(v)")[0] in ("Playing", "Paused"):
                on.add(JELLYFIN)
            return on
        except self.glib.Error as e:
            gone = ("ServiceUnknown", "NameHasNoOwner", "UnknownObject", "UnknownMethod", "UnknownInterface")
            return on if any(g in (self.gio.DBusError.get_remote_error(e) or "") for g in gone) else None

    def viewers(self):
        """The viewers of wired sources running now, whoever started them; None when the bus did not answer."""
        try:
            return [u[0] for u in self.call("org.freedesktop.systemd1", "/org/freedesktop/systemd1", "org.freedesktop.systemd1.Manager",
                                            "ListUnitsByPatterns", self.glib.Variant("(asas)", ([], [k + "@*" for k in (COMPUTER, STREAM, POPUP, RELAY)])), "(a(ssssssouso))")[0]
                    if u[3] in ("active", "activating", "reloading")]
        except self.glib.Error:
            return None

    def state(self, unit):
        """(is it installed, systemd's sub-state) of a service; None when the bus did not answer."""
        try:
            u = self.call("org.freedesktop.systemd1", "/org/freedesktop/systemd1", "org.freedesktop.systemd1.Manager", "ListUnitsByNames",
                          self.glib.Variant("(as)", ([unit],)), "(a(ssssssouso))")[0][0]
            return u[2] != "not-found", u[4]
        except (self.glib.Error, IndexError):
            return None

    def run(self, unit, on):
        """Queue a start or stop. "" when systemd took it, else why not; None when the bus did not answer (try again)."""
        try:
            self.call("org.freedesktop.systemd1", "/org/freedesktop/systemd1", "org.freedesktop.systemd1.Manager",
                      "StartUnit" if on else "StopUnit", self.glib.Variant("(ss)", (unit, "replace")), "(o)")
            return ""
        except self.glib.Error as e:
            err = self.gio.DBusError.get_remote_error(e) or ""
            return err.rsplit(".", 1)[-1] if err.startswith("org.freedesktop.systemd1.") else None


class Screen:
    def __init__(self, bus, show, rest, sources=(), phones=True, jellyfin=True, popup=None, clock=time.monotonic, follow=Follow, tell=lambda on, how: None):
        """popup: (input, seconds, the file that asks for it)"""
        self.bus, self.show, self.rest, self.clock = bus, show, rest, clock
        self.casts = [s for s, on in ((JELLYFIN, jellyfin), (PHONE, phones)) if on]
        self.units, self.names, self.looked, self.tell = dict(FIXED), {}, False, tell
        self.computers = {}                 # the services that show a computer: its address
        self.mirrors = {}                   # input: (its Follow, {what that screen shows: our service for it})
        self.popup, self.popup_unit, self.popup_until = popup, None, None
        for s in sources:
            try:
                if s.get("kind") == "screen":
                    if not re.fullmatch(ADDRESS, str(s["address"])):
                        raise ValueError(f"{s['name']!r}: the address of its machine is not known")
                    table = {x["id"]: unit(x) for x in s["sources"] if x.get("address")}
                    self.computers.update({table[x["id"]]: x["address"] for x in s["sources"] if x["id"] in table and x.get("kind") == "computer"})
                    f = follow(s["address"])
                    f.start()
                    self.mirrors[s["id"]] = f, dict(table, **{PHONE: template(RELAY, s["address"])})
                else:
                    self.units[s["id"]] = unit(s)
                    if s.get("kind") == "computer":
                        self.computers[self.units[s["id"]]] = s["address"]
                    if popup and popup[0] == s["id"] and s.get("kind") == "stream":
                        self.popup_unit = unit(s, popup=True)
                self.names[s["id"]] = s["name"]
            except (ValueError, KeyError, TypeError) as e:
                log(f"left out: {e}")
        self.done, self.playing, self.until, self.said = {}, [], None, None     # what each source was last told; what plays; when the hold ends

    def wanted(self, held):
        """{source: running?}. In Automatic the players people cast to always run, or no phone could find them; they have no window until they
        play. One that plays while a later one does is stopped, and started again once it is quiet."""
        every = [*self.units, *self.mirrors]
        if self.show != AUTO:
            return {s: s == self.show for s in every}
        return {s: s in self.casts and s not in self.playing[:-1] if s in (JELLYFIN, PHONE) else s == self.rest and not held for s in every}

    def service(self, s):
        """The service that shows source s now; None when it is a screen that has nothing we can show (a Jellyfin film, its desktop)."""
        if s not in self.mirrors:
            return self.units[s]
        f, table = self.mirrors[s]
        return table.get((f.now or {}).get("on"))

    def pop(self, now, showing):
        """The pop-up: asked for by a file, gone after its time."""
        if self.popup and os.path.exists(self.popup[2]):
            os.unlink(self.popup[2])
            if self.popup_unit and self.units[self.popup[0]] not in showing:
                if self.popup_until is None and self.bus.run(self.popup_unit, True):
                    log("the pop-up is not set up on this machine; see owl-node/screen/README.md")
                else:
                    self.popup_until = now + self.popup[1]
        elif self.popup_until is not None and now >= self.popup_until and self.bus.run(self.popup_unit, False) is not None:
            self.popup_until = None

    def step(self):
        p = self.bus.playing()
        if p is None:
            return                          # the desktop session is restarting: leave everything as it is
        if not self.looked:                 # a source that was unwired or changed: its viewer is not in our list any more
            on, ours = self.bus.viewers(), {*self.units.values(), *(u for _, t in self.mirrors.values() for u in t.values())}
            if on is None or any(self.bus.run(u, False) is None for u in on if u not in ours):
                return
            self.done = {u: None for u in ours}                # None: not told anything yet
            self.looked = True
        now = self.clock()
        self.playing = [s for s in self.playing if s in p] + [s for s in HOLD_S if s in p and s not in self.playing]
        if self.playing:
            self.until = now + HOLD_S[self.playing[-1]]
        want = self.wanted(self.until is not None and now < self.until)
        showing = {self.service(s): s for s in want if want[s]}
        for u in sorted(self.done, key=lambda u: u in showing):     # stops first: two video decoders at once are too much for a Pi
            if self.done[u] == (u in showing):
                continue
            r = self.bus.run(u, u in showing)
            if r is None:
                return
            self.done[u] = u in showing
            if r and u in showing:
                log(f"{self.names.get(showing[u], showing[u])} is not set up on this machine ({r}); see owl-node/screen/README.md")
        self.pop(now, showing)
        resting = [s for s in want if want[s] and (self.show != AUTO or s not in self.casts)]
        now_on = self.playing[-1] if self.show == AUTO and self.playing else resting[0] if resting else NOTHING
        if now_on != self.said:
            log(f"on screen: {self.names.get(now_on, now_on)}")
            self.said = now_on
            self.tell(now_on, "chosen" if self.show != AUTO else "cast" if self.playing else "rest")


class Watch(threading.Thread):
    """Looks every few seconds whether the picture that should be on this screen gets there, and tells Said. It only looks, on its own
    connection to the bus, so nothing it waits for holds up a switch of the source."""
    LOOK_S, ASK_S, STOPPED_S, SUNSHINE = 3, 15, 15, 47989

    def __init__(self, scr, bus, report, drm="/sys/class/drm", clock=time.monotonic, connect=socket.create_connection):
        super().__init__(daemon=True)
        self.scr, self.bus, self.report, self.drm, self.clock, self.connect = scr, bus, report, drm, clock, connect
        self.stopped, self.asked, self.over = {}, {}, threading.Event()        # unit: when it was last seen between two tries; address: (when, answered)

    def run(self):
        while not self.over.wait(self.LOOK_S):
            try:
                self.look()
            except Exception as e:  # noqa: BLE001 - a look that fails is tried again; the TV does not depend on it
                log(f"look: {type(e).__name__}: {e}")

    def look(self):
        on = self.scr.said
        if on is not None:
            self.report(on, self.hdmi(), self.trouble(on))

    def hdmi(self):
        for f in glob.glob(os.path.join(glob.escape(self.drm), "card*-HDMI-*", "status")):
            try:
                with open(f) as s:
                    if s.read().strip() == "connected":
                        return True
            except OSError:
                pass
        return False

    def answers(self, address):
        when, ok = self.asked.get(address, (None, None))
        if when is None or self.clock() - when >= self.ASK_S:
            try:
                self.connect((address, self.SUNSHINE), 2).close()
                ok = True
            except OSError:
                ok = False
            self.asked = {address: (self.clock(), ok)}
        return ok

    def trouble(self, on):
        scr = self.scr
        if on not in scr.units and on not in scr.mirrors or on in (JELLYFIN, PHONE):
            return None
        name, u = scr.names.get(on, on), scr.service(on)
        if u is None:
            other = scr.mirrors[on][0].now
            if other is None:
                return f"the machine of {name} does not answer"
            return f"a Jellyfin film is on {name}, and that is not passed on" if other["on"] == JELLYFIN else f"{name} shows nothing that can be passed on"
        if u in scr.computers and not self.answers(scr.computers[u]):
            return f"{scr.computers[u]} does not answer: is the computer on, and Sunshine running?"
        st, now = self.bus.state(u), self.clock()
        if st is None:
            return None
        if not st[0]:
            return "the program that shows it is not set up on this machine"
        if st[1] == "auto-restart":
            self.stopped = {u: now}
        if now - self.stopped.get(u, -1e9) < self.STOPPED_S:
            return "the program that shows it keeps stopping" + (": is Moonlight installed here, and paired with that computer?" if u in scr.computers else "")
        return None

    def stop(self):
        self.over.set()


def main(argv=None):
    ap = argparse.ArgumentParser()
    ap.add_argument("--block", default="")
    ap.add_argument("--room", default="")
    ap.add_argument("--show", choices=SHOW, default=AUTO)
    ap.add_argument("--rest", choices=REST, default=INPUTS[0])
    ap.add_argument("--sources", type=json.loads, default=[])
    ap.add_argument("--no-phones", action="store_true")
    ap.add_argument("--no-jellyfin", action="store_true")
    ap.add_argument("--popup", choices=(NOTHING, *INPUTS), default=NOTHING)
    ap.add_argument("--popup-s", type=int, default=20)
    a = ap.parse_args(argv)
    end = threading.Event()
    for s in (signal.SIGTERM, signal.SIGINT):
        signal.signal(s, lambda *_: end.set())
    try:
        said = Said()
    except OSError as e:
        said = None
        log(f"tcp/{STATE_PORT}: {e.strerror}: other screens and Home Assistant do not hear what is on this one")
    popup = (a.popup, a.popup_s, popup_file(a.block)) if a.block else None
    if popup and os.path.exists(popup[2]):
        os.unlink(popup[2])                 # an old one
    scr = Screen(Bus(), a.show, a.rest, a.sources, not a.no_phones, not a.no_jellyfin, popup, tell=said.say if said else lambda *_: None)
    say = lambda s: scr.names.get(s, s)  # noqa: E731
    log(f"block {a.block}: {say(a.show)}" + (f", otherwise {say(a.rest)}" if a.show == AUTO else ""))
    if said:
        Watch(scr, Bus(), said.report).start()
    zc = announce(a.room or a.block, a.block, PORT, SERVICE) if a.show == PHONE or a.show == AUTO and not a.no_phones else None
    try:
        while not end.wait(POLL_S):
            scr.step()
    finally:
        if zc is not None:
            zc.close()


if __name__ == "__main__":
    sys.exit(main())
