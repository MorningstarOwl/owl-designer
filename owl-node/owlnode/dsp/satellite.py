"""D3: processing on the satellites.

A satellite's `dsp` role is a PipeWire *executor*, not a designer: the hub compiles the design, splits off each
satellite's **share** (the block processes placed on that host, the links between its own PipeWire nodes, its meter
taps and the live control values) and pushes it over HTTP. The satellite applies it against its own PipeWire daemon
(PipeWire 1.2 on pinode: the block processes are `pipewire -c` clients, like the audio role's), persists it in
/var/lib/owl-node/dsp-share.json, restores it after a restart on its own, and reports its graph, the state of every
share link and the meter levels back. One deployer in the house (the hub's); the satellites keep their piece true.

  Hub side        SatClient: one polling thread per satellite with a dsp role (status at 2 Hz for live meters, the
                  graph at 1 Hz for the inventory), put_share(), control(), clear()
  Satellite side  ShareDeployer: apply/reconcile/control/status of one share; the server's satellite endpoints:
                    GET  /api/dsp/graph    this host's pw-dump (nodes, ports, links) for the hub's inventory
                    GET  /api/dsp/status   share digest, processes, wire states, meter taps, errors
                    GET  /api/dsp/share    PUT /api/dsp/share {share}   apply (or clear with an empty share)
                    POST /api/dsp/control  {set: [[node, control, value], ...], procs: {block: conf}}  live values
                    POST /api/dsp/clear

Share format (built by the compiler, see compiler.Desired.shares; `digest` identifies it on both sides):
  {design, host, blocks: {id: {type, label, params}}, procs: {id: conf}, block_nodes: {id: [node names]},
   links: [{src: {node, monitor, ports}, dst: {node, ports}, wire}], taps: {name: {node, monitor, ports, channels, ...}},
   controls: [[node, control, value]], digest}

A node takes no code or config from the network (roadmap phase 1a): it renders every block's process itself, from
`blocks` and its own block types, and ignores `procs` (the hub still sends them for nodes older than 0.14). The share,
live controls, clear, the injector and the hub backup need the house key (auth.py); the hub sends it only to nodes
added in the designer (`SatClient.trusted`), never to nodes it merely found in the registry.
"""
import hashlib, json, math, os, re, secrets, socket, threading, time, urllib.error, urllib.request
import http.client as http_client
from urllib.parse import urlsplit

from .. import VERSION, build_id, config
from ..config import atomic_write, read_json
from . import auth, pw
from . import blocks as B, screen as V

SHARE = os.path.join(config.STATE_DIR, "dsp-share.json")
PW_DIR = os.path.join(config.RUN_DIR, "dsp")
NODE_WAIT = 8
KEEP_PROPS = ("node.name", "media.class", "node.description", "node.nick", "application.name", "device.api",
              "priority.driver", "node.passive", "owl.dsp.block", "owl.dsp.meter", "audio.channels", "object.serial", "alsa.card",
              # what identifies a device when WirePlumber renames its node (inventory.ident)
              "device.profile.name", "api.alsa.card.name", "alsa.card_name", "device.serial", "device.bus-path")


def log(*a):
    print(time.strftime("%H:%M:%S"), "dsp:", *a, flush=True)


def share_digest(share):
    """Stable over what the satellite must run; `digest`, `design` and timing fields do not count."""
    # not `blocks` (informational: its params change type after a live set, 0 -> 0.0, and would force a re-push)
    core = {k: share.get(k) for k in ("procs", "links", "taps", "block_nodes")}
    core["controls"] = sorted([list(c) for c in share.get("controls") or []], key=lambda c: (c[0], c[1]))
    return hashlib.sha1(json.dumps(core, sort_keys=True).encode()).hexdigest()[:12]


def empty_share(host, design=None):
    return {"design": design, "host": host, "blocks": {}, "procs": {}, "block_nodes": {}, "links": [], "taps": {}, "controls": []}


def graph_objects(timeout=10):
    """pw-dump reduced to what pw.Graph() reads, small enough to ship every second."""
    import subprocess
    out = subprocess.run(["pw-dump", "--no-colors"], capture_output=True, timeout=timeout, text=True)
    if out.returncode != 0:
        raise RuntimeError(f"pw-dump: {out.stderr.strip()[:200]}")
    objs = []
    for o in pw.parse_dump(out.stdout):
        t = o.get("type")
        info = o.get("info") or {}
        if t == "PipeWire:Interface:Node":
            p = info.get("props") or {}
            objs.append({"id": o["id"], "type": t, "info": {"state": info.get("state"), "props": {k: p[k] for k in KEEP_PROPS if k in p}}})
        elif t == "PipeWire:Interface:Port":
            p = info.get("props") or {}
            objs.append({"id": o["id"], "type": t, "info": {"props": {k: p[k] for k in ("node.id", "port.name", "port.direction", "port.id", "port.monitor", "audio.channel") if k in p}}})
        elif t == "PipeWire:Interface:Link":
            objs.append({"id": o["id"], "type": t, "info": {k: info.get(k) for k in ("output-port-id", "input-port-id", "output-node-id", "input-node-id", "state")}})
    return objs


CTL_BAD = re.compile(r'["\\{}\[\]\x00-\x1f\x7f]')


def checked_control(c):
    """[node, control, value] from the network, checked before it reaches pw-cli's command line (a quote or a newline
    in a name would write a command of its own there)."""
    if not isinstance(c, (list, tuple)) or len(c) != 3:
        raise ValueError(f"a control is [node, control, value], not {c!r}")
    node, ctl, val = c
    if not isinstance(node, str) or not isinstance(ctl, str) or not node or not ctl or len(node) > 200 or len(ctl) > 100 \
            or CTL_BAD.search(node) or CTL_BAD.search(ctl):
        raise ValueError(f"bad control name {node!r} / {ctl!r}")
    v = float(val) if not isinstance(val, bool) else (1.0 if val else 0.0)
    if not math.isfinite(v):
        raise ValueError(f"bad control value {val!r}")
    return [node, ctl, v]


# ====================================================================== hub side
MAX_ANSWER = 32 << 20


class _Timed(socket.socket):
    """A socket whose whole answer has to be there by `until`: urllib's timeout starts again with every byte."""
    until = 0

    def recv_into(self, *a, **k):
        left = self.until - time.monotonic()
        if left <= 0:
            raise TimeoutError("timed out: the answer took too long")
        self.settimeout(min(left, self.each))
        return super().recv_into(*a, **k)


class _Connection(http_client.HTTPConnection):
    total = 10

    def connect(self):
        super().connect()
        plain, each = self.sock, self.timeout
        self.sock = _Timed(plain.family, plain.type, plain.proto, fileno=plain.detach())
        self.sock.settimeout(each)
        self.sock.each, self.sock.until = each, time.monotonic() + self.total


class _Opener(urllib.request.HTTPHandler):
    def http_open(self, req):
        return self.do_open(type("C", (_Connection,), {"total": req.timeout + req.slack}), req)


_open = urllib.request.build_opener(_Opener)


def http(method, url, body=None, timeout=3, token=None, slack=10):
    """-> (status, JSON). `timeout`: how long to wait for the next bytes; the whole answer may take `slack` s longer."""
    data = json.dumps(body).encode() if body is not None else None
    headers = {"Content-Type": "application/json"} if data else {}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    req = urllib.request.Request(url, data=data, method=method, headers=headers)
    req.slack = slack
    with _open.open(req, timeout=timeout) as r:
        got = r.read(MAX_ANSWER + 1)
        if len(got) > MAX_ANSWER:
            raise ValueError("the answer is too long")
        return r.status, json.loads(got or b"null")


_answered = {}          # host name with several addresses -> the one that answered


def checked_status(st):
    """A node's status with only what has the form it should: whatever a machine answers, the hub works on for the others."""
    st = dict(st)
    for k in ("paired", "share", "procs", "wires", "taps"):
        if st.get(k) is not None and not isinstance(st[k], dict):
            st.pop(k)
    for k in ("procs", "wires", "taps"):
        if st.get(k):
            st[k] = {n: v for n, v in st[k].items() if isinstance(v, dict)}
    return st


def ask(url, timeout=3, slack=2):
    """A node's status, asked with a challenge. -> (the address (http://ip:port) that answered, HTTP code, status,
    proved(salt)). proved: did the machine there just prove that it holds the key made with this salt (None: the house key)? It
    does that without showing the key (auth.move_proof); the proof names the address it was asked at, so nobody can pass on
    another's. Send what the proof was for to that address: a name may lead elsewhere next time."""
    u = urlsplit(url)
    ips = list(dict.fromkeys(a[4][0] for a in socket.getaddrinfo(u.hostname, None, socket.AF_INET)))
    if len(ips) > 1:                # a name that still has an old address too: the one that answered last comes first
        ips = sorted(ips, key=lambda x: x != _answered.get(u.hostname))[:4]
    nonce = secrets.token_hex(16)
    for ip in ips:
        at = f"http://{ip}:{u.port or 8362}"
        try:
            code, st = http("GET", f"{at}/api/dsp/status?challenge={nonce}", timeout=timeout, slack=slack)
            break
        except urllib.error.HTTPError:
            raise
        except OSError:
            if ip == ips[-1]:
                raise
    if len(ips) > 1:
        _answered[u.hostname] = ip
    good = code == 200 and isinstance(st, dict) and st.get("challenge") == nonce
    return at, code, st, lambda salt: bool(good and auth.move_proof_ok(nonce, ip, st.get("proof"), salt))


def http_error(e):
    """What a node said in its error answer (urllib raises HTTPError for 4xx/5xx)."""
    try:
        return (json.loads(e.read(65536) or b"{}") or {}).get("error") or f"HTTP {e.code}"
    except (ValueError, AttributeError, OSError):
        return f"HTTP {e.code}"


PROOF_S = 3             # a proof counts this long, and as long as the poll's last round took


class Unproved(Exception):
    pass


NOT_PAIRED = "not paired with this hub: add it with + Add a machine..."


class SatClient(threading.Thread):
    """The hub's view of one satellite dsp role. Polls its status (meters, wire states, share digest) and graph; the
    deployer pushes shares and live controls through it. `ok` = answered within the last few seconds."""

    def __init__(self, host, url, trusted=False, salt=None):
        super().__init__(daemon=True, name=f"sat-{host}")
        self.host, self.url = host, url.rstrip("/")
        self.status, self.graph, self.graph_time = None, None, 0
        self.ok, self.error, self.last_ok, self.seen = False, None, 0, False
        self.started_at = time.time()   # inventory: how long an address has gone unanswered
        self.version = self.build = None
        self.trusted = trusted          # added in the designer (NodeBook): gets a key, shares and backups
        self.salt = salt                # of its own key (NodeBook); None: it holds the house key
        self.sure = False               # it has proved its key before (NodeBook "trust"): then nothing goes to a machine that does not
        self.proof = None               # (address, salt, when): the last time it did
        self.round = 0                  # how long the poll's last round took
        self.last_own = 0               # like last_ok, but not for a machine that only answers under the name of one that is `sure`
        self.handover = threading.RLock()       # held while the node is given another key (nodes.py)
        self._halt = threading.Event()
        self.lock = threading.Lock()

    def run(self):
        while not self._halt.is_set():
            began = time.monotonic()
            try:
                st = self._ask(1.5)
                self._is_there(st)
                if time.time() - self.graph_time > 1.0:
                    code, g = http("GET", f"{self.url}/api/dsp/graph", timeout=2)
                    if code == 200:
                        with self.lock:
                            self.graph, self.graph_time = pw.Graph(g.get("objects") or []), time.time()
            except Unproved as e:
                self._fail(str(e))
            except Exception as e:
                self._fail(f"{type(e).__name__}: {str(e)[:80]}")
            self.round = time.monotonic() - began
            self._halt.wait(0.5 if self.ok else 5.0)

    def _is_there(self, st):
        with self.lock:
            now = time.time()
            self.status, self.ok, self.error, self.last_ok, self.seen = st, True, None, now, True
            self.version, self.build = st.get("version"), st.get("build")
            if self.proof or not self.sure:
                self.last_own = now

    @property
    def there(self):
        """Is it the node itself that answers, as far as the hub can tell?"""
        return self.ok and self.last_own >= self.last_ok

    def _fail(self, why):
        with self.lock:
            if self.ok:
                log(f"satellite {self.host}: lost ({why})")
            self.ok, self.error = False, why

    def stop(self):
        self._halt.set()

    def _ask(self, timeout):
        """-> the node's status; also notes whether it proved its key."""
        salt = self.salt
        at, code, st, proved = ask(self.url, timeout)
        good = code == 200 and isinstance(st, dict) and st.get("mode") == "satellite"
        # (a node that was given another name proves the key that only it has; the house key several may have)
        mine = good and (st.get("host") in (None, self.host) or bool(self.trusted and salt and proved(salt)))
        self.proof = (at, salt, time.monotonic()) if mine and self.trusted and proved(salt) else None
        if not mine:
            raise Unproved(f"HTTP {code}" if code != 200 else "not a satellite dsp role" if not good else
                           f"another machine answers at {self.url}: {str(st['host'])[:60]}")
        return checked_status(st)

    def access(self):
        """-> (address, key) for a call to this node's protected endpoints; no key for a node not added in the designer. The key
        goes only to the address where a machine just proved that it holds it. One that cannot: a node paired before keys
        gets the call without one (and takes it from this hub's address); under the name of a node that has proved its key
        before, it gets nothing at all."""
        if not self.trusted:
            return self.url, None
        if not self.sure and self.ok and (self.status or {}).get("auth") in (None, "legacy"):
            return self.url, None                       # has no key it could prove
        for fresh in (False, True):
            if fresh:
                self._ask(3)
            p = self.proof                              # the poll brings a new one each round, on a slow node less often
            if p and p[1] == self.salt and time.monotonic() - p[2] < PROOF_S + min(self.round, 10):
                return p[0], auth.node_key(p[1])
        if self.sure:
            raise Unproved(f"the machine at {self.url} does not hold {self.host}'s key: if it is {self.host}, add it again with its pairing code")
        return self.url, None

    def call(self, method, path, body=None, timeout=5):
        """One call to a protected endpoint of the node -> (HTTP code, answer). When its key is being replaced right now, the call
        waits for that (not long: until the node has it, the old one is good), or is made once more."""
        for again in (False, True):
            salt = self._salt(2)
            try:
                at, key = self.access()
                return http(method, at + path, body, timeout=timeout, token=key)
            except (Unproved, urllib.error.HTTPError) as e:
                if again or getattr(e, "code", 401) != 401 or self._salt(20) == salt:
                    raise

    def _salt(self, wait):
        """The salt of the node's key, once no other is being given to it; after `wait` seconds the one it had."""
        if self.handover.acquire(timeout=wait):
            self.handover.release()
        return self.salt

    def put_share(self, share, timeout=30):
        if not self.trusted:
            return False, f"{self.host}: {NOT_PAIRED}"
        try:
            code, r = self.call("PUT", "/api/dsp/share", {"share": share}, timeout=timeout)
            if code == 200 and r.get("ok"):
                self.poke()
                return True, r
            return False, (r.get("error") if isinstance(r, dict) else str(r)) or f"HTTP {code}"
        except urllib.error.HTTPError as e:
            return False, f"{self.host}: {http_error(e)}"
        except Unproved as e:
            return False, str(e)
        except Exception as e:
            return False, f"{self.host} unreachable: {type(e).__name__}: {str(e)[:80]}"

    def control(self, sets, procs=None, params=None, popup=()):
        """`popup`: Screen blocks there that show their pop-up now. Live values on the node: `sets` go to PipeWire; `params` ({block: params}) let the node re-render the block's
        restart config itself. `procs` (rendered configs) is only for nodes older than 0.14, which still use them."""
        if not self.trusted:
            return False, f"{self.host}: {NOT_PAIRED}"
        try:
            code, r = self.call("POST", "/api/dsp/control", {"set": sets, "procs": procs or {}, "params": params or {}, "popup": list(popup)})
            return code == 200 and r.get("ok"), r
        except urllib.error.HTTPError as e:
            return False, f"{self.host}: {http_error(e)}"
        except Unproved as e:
            return False, str(e)
        except Exception as e:
            return False, f"{self.host} unreachable: {type(e).__name__}"

    def poke(self):
        """Refresh the status right away (after a push)."""
        try:
            self._is_there(self._ask(2))
        except Exception:
            pass

    def share_digest(self):
        return ((self.status or {}).get("share") or {}).get("digest")

    def note_share_digest(self, digest):
        """The digest a live set on the node answered with: the node's share as of now, newer than the last poll."""
        if not digest:
            return
        with self.lock:
            st = dict(self.status or {})
            st["share"] = dict(st.get("share") or {}, digest=digest)
            self.status = st

    def public(self):
        st = self.status or {}
        return {"host": self.host, "url": self.url, "ok": self.ok, "error": self.error, "version": self.version, "build": self.build,
                "share": st.get("share"), "pipewire": st.get("pipewire"), "procs": len(st.get("procs") or {}),
                "last_ok": self.last_ok, "trusted": self.trusted, "auth": st.get("auth"), "key_id": st.get("key_id")}


# ====================================================================== satellite side
class ShareDeployer:
    """One share, kept true against this host's PipeWire. Mirrors the hub's Deployer for processes, links and taps
    (the hub's GraphOps), without patches, moves, inventory or a registry."""

    def __init__(self, cfg, taps):
        from .deploy import GraphOps
        self.ops = GraphOps(taps)
        self.cfg, self.taps = cfg, taps
        self.lock = threading.RLock()
        self.persist_share = pw.Debounced(self._write_share, 1.0)      # live controls: the file once a second
        self.share = read_json(SHARE, None) or empty_share(cfg.name)
        self.share.setdefault("digest", share_digest(self.share))
        self.applied_at, self.error, self.events, self.repairs = None, None, [], 0
        self.last_graph_error = None
        self.types = B.load()
        self._warned_procs = False
        os.makedirs(PW_DIR, exist_ok=True)
        if self.share.get("blocks") or self.share.get("procs") or self.share.get("links") or self.share.get("taps"):
            try:
                self.apply(self.share, restore=True)
            except Exception as e:
                self.error = str(e)
                self.event(f"restore of the saved share failed: {e} (the reconcile keeps trying)")

    @property
    def procs(self):
        return self.ops.procs

    def event(self, msg):
        log(msg)
        self.events.insert(0, {"time": time.time(), "msg": msg})
        del self.events[40:]

    def _taps_for(self, share, g):
        want = {}
        for name, t in (share.get("taps") or {}).items():
            ch = t.get("channels") or len(g.node_ports(t["node"], "out", monitor=bool(t.get("monitor")), idx=t.get("ports"))) or 2
            want[name] = ch
        return want

    def render(self, blocks):
        """{block id: process config}, rendered HERE from this node's own block types: the hub sends block types,
        labels and parameters, never configs or command lines."""
        procs = {}
        for bid, spec in (blocks or {}).items():
            if not isinstance(bid, str) or not B.ID_RE.match(bid):
                raise ValueError(f"block id {bid!r} must match {B.ID_RE.pattern}")
            if not isinstance(spec, dict):
                raise ValueError(f"block {bid}: expected {{type, label, params}}")
            bt = self.types.get(spec.get("type"))
            if bt is None:
                raise ValueError(f"block {bid}: type {spec.get('type')!r} is unknown to owl-node {VERSION} on {self.cfg.name} "
                                 "(update it to the hub's version)")
            if bt.engine == "meter":
                continue                       # a meter is a tap of the share (`taps`), not a process
            if bt.engine not in B.NODE_ENGINES:
                raise ValueError(f"block {bid}: a {bt.label} does not run on a node")
            procs[bid] = bt.render_conf(bt.ctx(bid, spec.get("label"), spec.get("params")))
        return procs

    def checked(self, share):
        """A share from the hub (or the saved one) with its processes rendered here and its controls checked."""
        share = dict(share)
        share["host"] = self.cfg.name
        share["procs"] = self.render(share.get("blocks"))
        share["controls"] = [checked_control(c) for c in share.get("controls") or []]
        for bid in share.get("block_nodes") or {}:
            if bid not in (share.get("blocks") or {}):
                raise ValueError(f"block_nodes names a block that is not in the share: {bid!r}")
        share["digest"] = share_digest(share)
        return share

    def apply(self, share, restore=False):
        with self.lock:
            t0 = time.time()
            share = self.checked(share)
            self.ops.start_procs(share.get("procs") or {})
            g, missing = self.ops.wait_nodes([n for bid in (share.get("procs") or {}) for n in (share.get("block_nodes") or {}).get(bid, [])])
            if missing and not restore:
                raise RuntimeError(f"block nodes did not appear: {', '.join(missing)}")
            self.taps.want(self._taps_for(share, g))
            g, _ = self.ops.wait_nodes(self.taps.nodes(), timeout=4)
            owned = []
            links = list(share.get("links") or []) + self.ops.tap_links(share.get("taps") or {})
            miss, created, pending = self.ops.ensure_links(g, links, owned)
            if miss and not restore:
                raise RuntimeError("links could not be made: " + "; ".join(f"{l['src']['node']} -> {l['dst']['node']} {l.get('error', '')}" for l in miss))
            stale = [r for r in (self.share.get("owned") or []) if r not in owned]
            removed = self.ops.remove_links(pw.dump(), stale) if stale else 0
            for node, ctl, val in share.get("controls") or []:
                n = g.node(node)
                if n:
                    pw.set_control(n["id"], ctl, val)
            share["owned"] = owned
            self.share, self.applied_at, self.error = share, time.time(), None
            atomic_write(SHARE, share)
            self.event(f"{'restored' if restore else 'applied'} share of {share.get('design')!r} ({share['digest']}) in {time.time() - t0:.1f} s: "
                       f"{len(share.get('procs') or {})} block process(es), {len(share.get('links') or [])} link(s) ({created} made, {removed} removed), "
                       f"{len(share.get('taps') or {})} tap(s)" + (f", {len(pending)} pending" if pending else "") + (f", {len(missing)} node(s) missing" if missing else ""))
            return {"ok": True, "digest": share["digest"], "seconds": round(time.time() - t0, 1), "links_created": created,
                    "pending": [l["wire"] for l in pending], "missing_nodes": missing}

    def clear(self):
        return self.apply(empty_share(self.cfg.name))

    def _write_share(self):
        with self.lock:
            atomic_write(SHARE, self.share)

    def control(self, sets, params=None, procs=None, popup=()):
        """Live values: `sets` straight to PipeWire; `params` ({block: params}) re-render the block's config here so a
        crash restart or a reboot comes back with them. `procs` (configs an older hub sends) are ignored."""
        sets = [checked_control(c) for c in sets or []]
        for bid in popup:
            if ((self.share.get("blocks") or {}).get(bid) or {}).get("type") == "screen":
                V.ask_popup(bid)
        rendered = {}
        for bid, p in (params or {}).items():
            spec = (self.share.get("blocks") or {}).get(bid)
            if spec is not None:
                spec = dict(spec, params=p if isinstance(p, dict) else {})
                rendered[bid] = (spec, self.render({bid: spec}).get(bid))
        if procs and not params and not self._warned_procs:
            self._warned_procs = True
            self.event("ignored process configs from the hub (an owl-node older than 0.14 there): update the hub")
        # live: straight to PipeWire (cached node ids, the long-lived pw-cli), not behind the reconcile's lock
        done = self.ops.send_controls([tuple(x) for x in sets])
        with self.lock:
            # the running process record and the saved share follow the live values (no restart; a crash restart or
            # a reboot comes back with them)
            for bid, (spec, conf) in rendered.items():
                self.share.setdefault("blocks", {})[bid] = spec
                if conf is None:
                    continue
                if bid in self.procs:
                    self.procs[bid].conf = conf
                self.share.setdefault("procs", {})[bid] = conf
            for node, ctl, val in sets:
                cs = self.share.setdefault("controls", [])
                cs[:] = [c for c in cs if not (c[0] == node and c[1] == ctl)] + [[node, ctl, val]]
            self.share["digest"] = share_digest(self.share)
        self.persist_share()
        return {"ok": True, "controls_set": done, "digest": self.share["digest"]}

    def reconcile(self):
        with self.lock:
            for p in self.procs.values():
                was = p.running()
                p.check()
                if not was and p.running():
                    self.event(f"block process {p.name} restarted")
            try:
                g = self.ops.remember(pw.dump())
                self.last_graph_error = None
            except Exception as e:
                self.last_graph_error = str(e)
                return
            self.taps.want(self._taps_for(self.share, g))
            owned = []
            links = list(self.share.get("links") or []) + self.ops.tap_links(self.share.get("taps") or {})
            missing, created, pending = self.ops.ensure_links(g, links, owned)
            if created:
                self.repairs += created
                self.event(f"re-made {created} link(s)")
            if owned != self.share.get("owned"):
                self.share["owned"] = owned
                atomic_write(SHARE, self.share)

    def status(self):
        with self.lock:
            try:
                g = pw.dump()
            except Exception as e:
                g = pw.Graph([])
                self.last_graph_error = str(e)
            have = g.link_set()
            wires = {}
            for l in self.share.get("links") or []:
                w = wires.setdefault(l["wire"], {"state": "ok", "detail": []})
                if not g.node(l["src"]["node"]) or not g.node(l["dst"]["node"]):
                    w["state"] = "pending"
                    w["detail"].append(f"waiting for {l['src']['node'] if not g.node(l['src']['node']) else l['dst']['node']} on {self.cfg.name}")
                    continue
                pairs = self.ops.resolve(g, l)
                bad = [1 for sp, dp in pairs if (sp["id"], dp["id"]) not in have]
                if bad or not pairs:
                    w["state"] = "missing"
                    w["detail"].append(f"{len(bad)} of {len(pairs)} links missing on {self.cfg.name}")
            tstats = self.taps.stats()
            taps = {name: dict(t, stats=tstats.get(name)) for name, t in (self.share.get("taps") or {}).items()}
            procs = {bid: dict(p.info(), nodes={n: bool(g.node(n)) for n in (self.share.get("block_nodes") or {}).get(bid, [])})
                     for bid, p in self.procs.items()}
            return {"mode": "satellite", "host": self.cfg.name, "version": VERSION, "build": build_id(), "time": time.time(),
                    "share": {"digest": self.share.get("digest"), "design": self.share.get("design"), "applied_at": self.applied_at,
                              "blocks": sorted((self.share.get("blocks") or {}).keys()), "error": self.error},
                    "procs": procs, "wires": wires, "taps": taps, "repairs": self.repairs, "events": self.events[:20],
                    "pw_error": self.last_graph_error}

    def stop(self):
        self.persist_share.flush()
        self.ops.pwctl.stop()
        with self.lock:
            for p in self.procs.values():
                p.stop()
            self.taps.stop()
