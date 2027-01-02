"""A new machine joins this hub by itself. The designer's "Add a machine" makes a one-time pass and shows one line to
paste there:

  curl -fsSL http://<hub>:8361/join/<pass> | bash

  GET  /api/dsp/join/<pass>/script    (the controller's /join/<pass>) kit/join.sh with this hub's address and the pass in it
  GET  /api/dsp/join/<pass>/kit       the installer and this hub's own code as a .tgz: the node runs what the hub runs
  POST /api/dsp/join/<pass>/hello     {name, address} -> {name}: a name no other machine of the house has
  POST /api/dsp/join/<pass>/step      {step}: what it is doing, for the designer
  POST /api/dsp/join/<pass>/failed    {error}
  POST /api/dsp/join/<pass>/done      {address, code, tv}: its dsp role runs (tv: "ready", or why its TV is not set up); the hub pairs it with the pairing code its
                                      installer made (nodes.py) and gives it a key of its own. This uses the pass up
  POST /api/dsp/join                  (the designer) a new pass; GET /api/dsp/join: how each one is doing, without the pass

A pass lives half an hour, in memory only: a restarted hub has forgotten it. It lets a machine in, nothing else: it is
not a key, and it never reaches the design. Like the rest of the designer's API, making one takes no login (websec.py)."""
import hmac, io, os, re, secrets, tarfile, threading, time

from .. import VERSION, build_id
from . import auth

TTL_S = 30 * 60
MAX_PASSES = 5
ROOT = os.path.normpath(os.path.join(os.path.dirname(__file__), "..", ".."))        # /opt/owl-node, or owl-node/ of a checkout
FILES = ("install.sh", "docker-compose.yml", "registry-container-config", "entrypoint.sh", "host", "ptp", "mediamtx", "screen")
EXPIRED = "this line has been used or is too old: make a new one in the designer (Devices, Add a machine)"


class JoinError(Exception):
    pass


class Joins:
    def __init__(self, now=time.time):
        self.now, self.lock, self.passes = now, threading.Lock(), {}

    def _prune(self):
        self.passes = {p: e for p, e in self.passes.items() if e["expires_at"] > self.now()}

    def make(self):
        c = "".join(secrets.choice(auth.CODE_ALPHABET) for _ in range(12))
        pw = f"{c[:4]}-{c[4:8]}-{c[8:]}"
        with self.lock:
            self._prune()
            while len(self.passes) >= MAX_PASSES:                       # the oldest makes room
                self.passes.pop(min(self.passes, key=lambda p: self.passes[p]["expires_at"]))
            self.passes[pw] = {"id": secrets.token_hex(6), "expires_at": self.now() + TTL_S, "state": "waiting", "step": None,
                               "name": None, "host": None, "label": None, "error": None, "tv": None}
            return pw, dict(self.passes[pw])

    def listing(self):
        with self.lock:
            self._prune()
            return [dict(e) for e in self.passes.values()]

    def _entry(self, pw):
        self._prune()
        hit = next((e for p, e in self.passes.items() if hmac.compare_digest(p.encode(), str(pw).encode())), None)
        if hit is None or hit["state"] in ("joining", "joined"):
            raise JoinError(EXPIRED)
        return hit

    def check(self, pw):
        with self.lock:
            return dict(self._entry(pw))

    def note(self, pw, **what):
        with self.lock:
            e = self._entry(pw)
            e.update(what, expires_at=max(e["expires_at"], self.now() + TTL_S / 2))      # at work: it does not run out now
            return dict(e)

    def join(self, pw, add):
        """Run add() -> the node book's answer under this pass, which only one machine can use, and only once. A failed
        try leaves the pass usable, so the same line can be pasted again."""
        with self.lock:
            e = self._entry(pw)
            e.update(state="joining", step="pairing with the hub")
        try:
            r = add()
        except Exception as x:
            with self.lock:
                e.update(state="failed", error=str(x)[:300])
            raise
        with self.lock:
            e.update(state="joined", step=None, error=None, host=r["host"], label=r.get("label") or r["host"])
        return r

    def tv(self, pw, says):
        """What the machine that just joined said about its TV, for the designer: "ready", or why not."""
        with self.lock:
            if pw in self.passes:
                self.passes[pw]["tv"] = says or None


def free_name(want, address, hub, nodes):
    """A machine name nobody else answers to. Two fresh Pis are both called raspberrypi, and a design knows machines by
    name. nodes: {name: (its address, whether it answers now)}. A name whose machine is silent is given out again: it is
    most likely that machine, set up afresh, and the design's blocks there come back with it."""
    want = re.sub(r"[^A-Za-z0-9_-]+", "-", str(want or "")).strip("-_")[:50] or "machine"

    def taken(n):
        if n == hub:
            return True
        there = nodes.get(n)
        return bool(there and there[1] and there[0] != address)
    name, i = want, 2
    while taken(name):
        name, i = f"{want}-{i}", i + 1
    return name


def _kit_dir():
    k = os.path.join(ROOT, "kit")
    # in the image the kit holds copies of the installer's files; in a checkout they are next to it
    return k, (k if os.path.exists(os.path.join(k, "install.sh")) else ROOT)


def script(hub_url, pw):
    with open(os.path.join(_kit_dir()[0], "join.sh")) as f:
        s = f.read()
    for k, v in (("@HUB@", hub_url), ("@PASS@", pw), ("@VERSION@", VERSION), ("@BUILD@", build_id())):
        if not re.fullmatch(r"[A-Za-z0-9:/._-]+", v):                    # it ends up in a shell script
            raise JoinError(f"cannot make a join line for the address {hub_url!r}")
        s = s.replace(k, v)
    return s


def refusal(why):
    """What a dead line answers: `curl | bash` shows this instead of doing nothing."""
    return "echo 'owl: " + re.sub(r"[^A-Za-z0-9 .,:()_-]", "", why) + "' >&2; exit 1\n"


def kit():
    """The .tgz the new machine unpacks: install.sh and what it reads, this hub's code, and a Dockerfile that puts that
    code on the published image."""
    own, files = _kit_dir()
    buf = io.BytesIO()

    def clean(t):
        if os.path.basename(t.name) == "__pycache__" or t.name.endswith(".pyc"):
            return None
        t.uid = t.gid = 0
        t.uname = t.gname = ""
        return t
    with tarfile.open(fileobj=buf, mode="w:gz", compresslevel=6, dereference=True) as tar:
        for f in FILES:
            tar.add(os.path.join(files, f), f, filter=clean)
        tar.add(os.path.join(own, "join.Dockerfile"), "Dockerfile", filter=clean)
        for f in ("join.sh", "join.Dockerfile"):
            tar.add(os.path.join(own, f), f"kit/{f}", filter=clean)
        for d in ("owlnode", "dsp"):
            tar.add(os.path.join(ROOT, d), d, filter=clean)
    return buf.getvalue()
