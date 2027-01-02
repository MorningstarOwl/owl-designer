"""Every port in the house as blocks with ports, from two sources, refreshed live:
  the hub's PipeWire graph  -> one block per device or app node (ALSA in/out, HDMI, squeezelite, ...); the hub's own
                               AES67 nodes are hidden (they are transport the compiler allocates)
  the NMOS registry         -> one block per node with its senders as outputs and receivers as inputs (every
                               satellite; the hub's video senders too, its audio ones being transport)
Block ids are stable across refreshes: pw:<host>:<node base name> and nmos:<node name>; port ids: in/out/monitor for
PipeWire nodes, tx:<sender uuid> / rx:<receiver uuid> for NMOS.

A device's id does not follow WirePlumber's renames (base_name): a sound card's node is named
<api>_<dir>.<device>.<profile>, and WirePlumber appends .2, .3, ... when that name is taken, including by a node it has
not forgotten after a profile switch or a re-plug (2026-12-06: WiseOwl's three devices had become
...hdmi-stereo.8, ...analog-stereo.39 and ...analog-stereo.38 while the layout still held them without suffixes). The
block's id is the base name, its `node` the name PipeWire uses now (what links are made with), and `aliases` the ids it
also answers to; Inventory.block() finds a device under any of them, so a design keeps the ids it was drawn with."""
import re, threading, time

from . import pw
from .satellite import SatClient, ask
from .. import ptp
from .. import VERSION, build_id
from ..config import slug

DSP_PORT = 8362
MOVE_AFTER_S = 30          # a book node silent this long at its address, registered at another: try that one
MOVE_RETRY_S = 60

SHOW_CLASSES = {"Audio/Sink": "sink", "Audio/Source": "source", "Audio/Duplex": "duplex",
                "Stream/Output/Audio": "app-out", "Stream/Input/Audio": "app-in", "Audio/Source/Virtual": "source",
                "Audio/Sink/Virtual": "sink"}
AUDIO, VIDEO, MUX = "urn:x-nmos:format:audio", "urn:x-nmos:format:video", "urn:x-nmos:format:mux"
DEVICE_PREFIXES = ("alsa_input.", "alsa_output.", "bluez_input.", "bluez_output.")
_SUFFIX = re.compile(r"\.(\d{1,3})$")
_PROFILE = re.compile(r"^[a-z][a-z0-9-]*$")      # analog-stereo, hdmi-stereo-extra1, pro-output-0, mono-fallback, ...


def base_name(name, props=None):
    """A device node's name without the numeric suffix WirePlumber adds when the name is taken: the suffix comes after the
    profile (".analog-stereo.39"). With the node's device.profile.name that is exact; without it (a satellite's graph
    before 0.14.2 carries no profile) the last part before the suffix must look like a profile: lower case, digits and
    hyphens, which a device part never is (pci-0000_c5_00, usb-C-Media_..., platform-soc_...). Anything else, an app's
    stream above all, keeps its name."""
    if not name or not name.startswith(DEVICE_PREFIXES):
        return name
    m = _SUFFIX.search(name)
    if not m:
        return name
    stem = name[:m.start()]
    prof = (props or {}).get("device.profile.name")
    if prof:
        return stem if stem.endswith("." + prof) else name
    head, _, last = stem.rpartition(".")
    return stem if head.count(".") >= 1 and _PROFILE.match(last) else name


def ident(n):
    """What identifies a device across renames, as far as its node says: the base name, the profile, the card's name,
    its USB serial or bus path, the app. The designer compares these to offer "this looks like X, which was here before"."""
    p = n["props"]
    out = {"base": base_name(n["name"], p), "profile": p.get("device.profile.name"),
           "card": p.get("api.alsa.card.name") or p.get("alsa.card_name"), "serial": p.get("device.serial"),
           "bus": p.get("device.bus-path"), "app": p.get("application.name")}
    return {k: v for k, v in out.items() if v not in (None, "")}


def hidden(n, satellite=False):
    """The hub's AES67 nodes are transport the compiler allocates; a satellite's are shown (D3): its receiver is a
    source its blocks read from and its sender a sink they feed, and the compiler uses the same nodes for the
    automatic transport of cross-host wires."""
    p, name = n["props"], n["name"] or ""
    aes = name.startswith("aes67-") or p.get("device.api") == "aes67"
    return (name.startswith("owl-") or (aes and not satellite)
            or p.get("owl.dsp.block") or p.get("owl.dsp.meter") or p.get("node.passive") in (True, "true")
            or p.get("application.name") in ("pw-dump", "pw-cli", "pw-link", "pw-record", "pw-cat", "pw-play"))


def pw_blocks(graph, host, satellite=False, live=True):
    out = []
    for n in graph.nodes.values():
        kind = SHOW_CLASSES.get(n["class"] or "")
        if not kind or not n["name"] or hidden(n, satellite):
            continue
        p = n["props"]
        ins = graph.node_ports(n["name"], "in")
        outs = graph.node_ports(n["name"], "out", monitor=False)
        mons = graph.node_ports(n["name"], "out", monitor=True)
        inputs, outputs = [], []
        if ins:
            inputs.append({"id": "in", "label": "in", "media": "audio", "channels": len(ins),
                           "pw": {"node": n["name"], "dir": "in"}})
        if outs:
            outputs.append({"id": "out", "label": "out" if kind != "source" else "capture", "media": "audio",
                            "channels": len(outs), "pw": {"node": n["name"], "dir": "out", "monitor": False}})
        if mons:
            outputs.append({"id": "monitor", "label": "monitor", "media": "audio", "channels": len(mons),
                            "pw": {"node": n["name"], "dir": "out", "monitor": True}})
        if not inputs and not outputs:
            continue
        label = p.get("node.description") or p.get("node.nick") or n["name"]
        sub = p.get("application.name") or p.get("device.api") or (n["class"] or "").split("/")[0]
        if p.get("device.api") == "alsa":
            sub = "ALSA " + ("input" if kind == "source" else "output" if kind == "sink" else "duplex")
        if p.get("device.api") == "aes67" or n["name"].startswith("aes67-"):
            sub = "AES67 " + ("receiver" if kind == "source" else "sender")
        out.append({"id": f"pw:{host}:{n['name']}", "kind": "device", "source": "pipewire", "host": host,
                    "label": label, "sub": sub, "class": kind, "node": n["name"], "inputs": inputs, "outputs": outputs,
                    "live": live, "driver": p.get("priority.driver"), "ident": ident(n)})
    stable_ids(out, host)
    out.sort(key=lambda b: (b["class"], b["label"]))
    return out


def stable_ids(blocks, host):
    """A device whose node carries WirePlumber's suffix gets its base name as its id, the suffixed one as an alias. Two
    devices of one base on one host (two identical USB cards: the suffix is what tells them apart) keep their names."""
    per_base = {}
    for b in blocks:
        per_base.setdefault(b["ident"]["base"], []).append(b)
    for base, bs in per_base.items():
        if len(bs) == 1 and bs[0]["node"] != base:
            b = bs[0]
            b["aliases"] = [b["id"]]
            b["id"] = f"pw:{host}:{base}"


def resolve(blocks, bid):
    """The device block a design's id means, also when PipeWire has renamed its node since (a suffix added, changed or
    dropped): the one device on that host whose base name the id names. None when there is no such device or more than
    one could be meant."""
    for b in blocks:
        if b["id"] == bid:
            return b
    if not isinstance(bid, str) or not bid.startswith("pw:") or bid.count(":") < 2:
        return None
    _, host, name = bid.split(":", 2)
    want = {name, base_name(name)}
    hits = [b for b in blocks if b.get("source") == "pipewire" and b.get("host") == host
            and (b.get("node") in want or (b.get("ident") or {}).get("base") in want or bid in (b.get("aliases") or ()))]
    return hits[0] if len(hits) == 1 else None


def nmos_blocks(g, hub_node_id, hub_name):
    """g = the controller's graph() (registry nodes/devices/senders/receivers/flows + owl status)."""
    flows = {f["id"]: f for f in g.get("flows", [])}
    dev_node = {d["id"]: d["node_id"] for d in g.get("devices", [])}
    blocks = {}
    for n in g.get("nodes", []):
        st = (g.get("status") or {}).get(n["id"])
        if not st and not any(dev_node.get(d) == n["id"] for d in dev_node):
            continue                                   # the registry's own node: no devices
        name = (st or {}).get("name") or slug(n.get("label") or n.get("hostname") or n["id"])
        if n["id"] == hub_node_id:
            name = hub_name
        host = ((n.get("api") or {}).get("endpoints") or [{}])[0].get("host")
        blocks[n["id"]] = {"id": f"nmos:{name}", "kind": "device", "source": "nmos", "host": name,
                           "label": n.get("label") or name, "sub": host or "", "class": "node", "node_id": n["id"],
                           "inputs": [], "outputs": [], "live": True, "is_hub": n["id"] == hub_node_id,
                           "status": st, "area": (n.get("tags") or {}).get("urn:x-owl:area", [None])[0]}
    def media_of(fmt):
        return "audio" if fmt == AUDIO else "video" if fmt in (VIDEO, MUX) else "other"
    for s in g.get("senders", []):
        b = blocks.get(dev_node.get(s["device_id"]))
        if not b:
            continue
        f = flows.get(s["flow_id"]) or {}
        media = media_of(f.get("format"))
        if b["is_hub"] and media == "audio":
            continue                                   # transport: allocated by the compiler
        mt = f.get("media_type")
        if f.get("format") == MUX:
            mt = next((flows[p].get("media_type") for p in f.get("parents", []) if p in flows), mt)
        b["outputs"].append({"id": f"tx:{s['id']}", "label": s.get("label") or "sender", "media": media,
                             "channels": len(f.get("channels") or []) or None, "media_type": mt,
                             "nmos": {"sender": s["id"], "transport": s.get("transport"),
                                      "pw_node": (s.get("tags") or {}).get("urn:x-owl:pipewire-node", [None])[0],
                                      "preview": (s.get("tags") or {}).get("urn:x-owl:preview-page", [None])[0],
                                      "subscription": s.get("subscription")}})
    for r in g.get("receivers", []):
        b = blocks.get(dev_node.get(r["device_id"]))
        if not b:
            continue
        media = media_of(r.get("format"))
        if b["is_hub"] and media == "audio":
            continue
        b["inputs"].append({"id": f"rx:{r['id']}", "label": r.get("label") or "receiver", "media": media,
                            "channels": None, "media_types": (r.get("caps") or {}).get("media_types"),
                            "nmos": {"receiver": r["id"], "transport": r.get("transport"),
                                     "pw_node": (r.get("tags") or {}).get("urn:x-owl:pipewire-node", [None])[0],
                                     "subscription": r.get("subscription")}})
    out = [b for b in blocks.values() if b["inputs"] or b["outputs"] or not b["is_hub"]]
    out.sort(key=lambda b: (not b["is_hub"], b["label"]))
    return out


def sap_blocks(streams, owl_sessions=(), owl_ips=()):
    """Announced AES67 streams (sap.Directory.list()) that are not owl-nodes -> network device blocks. A stream of more
    than two channels (a Dante flow) also offers each channel pair as an output, so one pair can be wired on its own."""
    out = []
    for st in streams:
        if st["name"] in owl_sessions or st["origin"] in owl_ips:
            continue                                   # an owl-node's own sender: it is in the designer through NMOS
        ch = st.get("channels") or 0
        outputs = []
        if not st.get("error"):
            info = {"stream": st["id"], "sdp": st["sdp"], "name": st["name"], "channels": ch}
            outputs.append({"id": "out", "label": "all channels" if ch > 2 else "out", "media": "audio", "channels": ch,
                            "sap": dict(info, ports=None)})
            if ch > 2:
                for i in range(0, ch - 1, 2):
                    outputs.append({"id": f"ch{i + 1}-{i + 2}", "label": f"channels {i + 1}-{i + 2}", "media": "audio",
                                    "channels": 2, "sap": dict(info, ports=[i, i + 1])})
                if ch % 2:
                    outputs.append({"id": f"ch{ch}", "label": f"channel {ch}", "media": "audio", "channels": 1,
                                    "sap": dict(info, ports=[ch - 1])})
        f = st.get("format") or {}
        sub = (f"AES67 stream (SAP) · {st['origin']} · {st.get('group')}:{st.get('port')} · "
               f"{f.get('encoding')}/{f.get('rate')}/{ch}" if not st.get("error") else f"AES67 stream (SAP), not playable: {st['error']}")
        out.append({"id": f"sap:{st['id']}", "kind": "device", "source": "sap", "host": "aes67", "label": st["name"],
                    "sub": sub, "class": "source", "inputs": [], "outputs": outputs, "live": not st.get("error"),
                    "origin": st["origin"]})
    return out


class Inventory:
    """Refreshed on demand (cached ~1.5 s). hub_receivers/hub_senders: the hub's audio transport for the compiler."""

    def __init__(self, cfg, controller):
        self.cfg, self.ctl = cfg, controller
        self.graph, self.nmos, self.time = None, None, 0
        self.blocks, self.hub_receivers, self.hub_senders = [], [], []
        self.senders, self.receivers, self.flows = {}, {}, {}
        self.error = None
        self._probes = {}
        self.sats = {}                  # host -> SatClient (D3: every non-hub owl-node is probed for a dsp role)
        self.book = None                # E1: NodeBook (nodes added by address in the designer), set by the server
        self.node_transport = {}        # host -> {senders: [...], receivers: [...]} (audio, with PipeWire node tags)
        self.sap = None                 # sap.Directory of announced third-party AES67 streams, set by the server
        self._follow_tried = {}         # host -> when the hub last asked a moved node to prove itself

    def refresh(self, max_age=1.5):
        if time.time() - self.time < max_age and self.graph is not None:
            return self
        errs = []
        try:
            self.graph = pw.dump()
        except Exception as e:
            errs.append(f"pw-dump: {e}")
            if self.graph is None:
                self.graph = pw.Graph([])
        try:
            self.nmos = self.ctl.graph()
            if self.nmos.get("error"):
                errs.append(self.nmos["error"])
        except Exception as e:
            errs.append(f"registry: {e}")
            self.nmos = self.nmos or {"nodes": [], "devices": [], "senders": [], "receivers": [], "flows": [], "status": {}}
        self.error = "; ".join(errs) or None
        self.senders = {s["id"]: s for s in self.nmos.get("senders", [])}
        self.receivers = {r["id"]: r for r in self.nmos.get("receivers", [])}
        self.flows = {f["id"]: f for f in self.nmos.get("flows", [])}
        hub_devs = {d["id"] for d in self.nmos.get("devices", []) if d["node_id"] == self.cfg.node_id}
        self.hub_receivers = [r for r in self.receivers.values() if r["device_id"] in hub_devs and r.get("format") == AUDIO
                              and (r.get("tags") or {}).get("urn:x-owl:pipewire-node")]
        self.hub_senders = [s for s in self.senders.values() if s["device_id"] in hub_devs
                            and (self.flows.get(s["flow_id"]) or {}).get("format") == AUDIO
                            and (s.get("tags") or {}).get("urn:x-owl:pipewire-node")]
        self._find_satellites()
        self.node_transport = self._transport()
        self.blocks = pw_blocks(self.graph, self.cfg.name) + nmos_blocks(self.nmos, self.cfg.node_id, self.cfg.name)
        for host, c in self.sats.items():
            if c.graph is not None:
                self.blocks += pw_blocks(c.graph, host, satellite=True, live=c.ok)
            self.blocks += self._transport_placeholders(host, c.graph)
        if self.sap is not None:
            owl_sessions = {t for s_ in self.senders.values() for t in (s_.get("tags") or {}).get("urn:x-owl:sap-session", [])}
            owl_ips = {((n.get("api") or {}).get("endpoints") or [{}])[0].get("host")
                       for n in self.nmos.get("nodes", []) if (self.nmos.get("status") or {}).get(n["id"])} | {self.cfg.ip}
            self.blocks += sap_blocks(self.sap.list(), owl_sessions, owl_ips)
        self.time = time.time()
        return self

    def _transport_placeholders(self, host, graph):
        """A satellite's AES67 receiver node exists only while the receiver is patched (its sender's while enabled), and
        a design may both patch it and read from it: the registry knows the node names (urn:x-owl:pipewire-node), so
        a receiver or sender whose node is absent from the satellite's graph is still a device block (live: false;
        its links stay pending on the satellite until the node appears). Found 2026-11-10: a block test design
        unpatched pinode RX 1 and the strict restore of the Living room design then had no pw:pinode:aes67-rx-pinode-1."""
        from .compiler import sender_channels
        out = []
        tr = self.node_transport.get(host) or {}
        for r in tr.get("receivers", []):
            n = r["pw_node"]
            if graph is not None and graph.node(n):
                continue
            sub = self.senders.get((r.get("subscription") or {}).get("sender_id") or "")
            rch = sender_channels(sub) if sub else 2
            out.append({"id": f"pw:{host}:{n}", "kind": "device", "source": "pipewire", "host": host, "label": f"AES67 RX {r.get('label')}",
                        "sub": "AES67 receiver (not patched: no node yet)", "class": "source", "node": n, "inputs": [],
                        "outputs": [{"id": "out", "label": "capture", "media": "audio", "channels": rch, "pw": {"node": n, "dir": "out", "monitor": False}}],
                        "live": False, "driver": None})
        for s_ in tr.get("senders", []):
            n = s_["pw_node"]
            if graph is not None and graph.node(n):
                continue
            out.append({"id": f"pw:{host}:{n}", "kind": "device", "source": "pipewire", "host": host, "label": f"AES67 TX: {s_.get('label')}",
                        "sub": "AES67 sender (disabled: no node yet)", "class": "sink", "node": n,
                        "inputs": [{"id": "in", "label": "in", "media": "audio", "channels": sender_channels(s_), "pw": {"node": n, "dir": "in"}}], "outputs": [],
                        "live": False, "driver": None})
        return out

    def _find_satellites(self):
        """One SatClient per registered owl-node that is not the hub: it probes :8362 (dsp role) and keeps polling.
        `self.sats` holds only the ones that have answered as a satellite dsp at least once. E1: plus every node added
        by address (the book); a node removed in the designer is ignored here even while it stays registered.
        Only book nodes are `trusted` (a key, shares, backups): anything can register in the NMOS registry."""
        book = self.book
        book_urls = {}
        if book is not None:
            for e in book.entries():
                book_urls[e["host"]] = e["url"]
                c = self._probes.get(e["host"])
                if c is not None and c.url != e["url"]:            # re-added at another address
                    self.drop_satellite(e["host"])
                    c = None
                if c is None:
                    c = self._probes[e["host"]] = SatClient(e["host"], e["url"], trusted=True, salt=e.get("salt"))
                    c.start()
                c.trusted = True                          # added in the designer (a node found in the registry first, too)
                if c.handover.acquire(blocking=False):    # (else it is being given another key: nodes.py sets it)
                    try:
                        c.salt, c.sure = book.holds(e["host"])
                    finally:
                        c.handover.release()
        for n in self.nmos.get("nodes", []):
            st = (self.nmos.get("status") or {}).get(n["id"])
            if not st or n["id"] == self.cfg.node_id:
                continue
            name = st.get("name")
            host = ((n.get("api") or {}).get("endpoints") or [{}])[0].get("host")
            port = (st.get("dsp") or {}).get("port") or DSP_PORT
            if name and host and book is not None and name in book_urls:
                self._follow_moved(name, host, port, book_urls[name])
            if not name or not host or name in self._probes or (book is not None and book.is_removed(name)):
                continue
            c = self._probes[name] = SatClient(name, f"http://{host}:{port}")
            c.start()
        for name, c in self._probes.items():
            if c.seen and name not in self.sats:
                self.sats[name] = c
                print(time.strftime("%H:%M:%S"), f"dsp: satellite dsp role found on {name} ({c.url}, owl-node {c.version})", flush=True)

    def _follow_moved(self, name, host, port, book_url):
        """A node added by address answers no more there, and the registry shows it at another address (it re-registers
        from wherever it is now): when the machine there proves it holds this hub's key (auth.py), point the book at
        it. Without this the hub kept polling the old address, and the node's wires stayed down, until someone added
        it again by hand. In a thread: the probe takes up to 3 s."""
        url = f"http://{host}:{port}"
        now = time.time()
        c = self._probes.get(name)
        if url == book_url.rstrip("/") or c is None or getattr(c, "there", c.ok):
            return
        if now - max(getattr(c, "last_own", c.last_ok) or 0, getattr(c, "started_at", 0)) < MOVE_AFTER_S:
            return
        if now - self._follow_tried.get(name, 0) < MOVE_RETRY_S:
            return
        self._follow_tried[name] = now
        threading.Thread(target=self._try_follow, args=(name, host, url, book_url), daemon=True, name=f"follow-{name}").start()

    def _try_follow(self, name, host, url, old):
        try:
            _, code, st, proved = ask(url)
        except Exception as e:
            _log(f"dsp: node {name} is registered at {host} now, but its dsp role does not answer there ({type(e).__name__})")
            return
        if code != 200 or not isinstance(st, dict) or st.get("mode") != "satellite" or st.get("host") != name:
            return
        if not any(proved(s) for s in (self.book.movers(name) if self.book is not None else [None])):
            _log(f"dsp: node {name} is registered at {host} now, but the machine there cannot prove it is the node paired "
                 f"here (an owl-node too old to answer, or another machine): + Add a machine... by its address ({host}) takes it")
            return
        if self.book is not None and self.book.move(name, url):
            _log(f"dsp: node {name} moved: {old} -> {url} (it proved it holds this hub's key)")
            self.time = 0

    def drop_satellite(self, host):
        """Forget a satellite (removed in the designer): stop polling it; its devices leave the canvas."""
        c = self._probes.pop(host, None)
        self.sats.pop(host, None)
        if c is not None:
            c.stop()
        self.time = 0

    def _transport(self):
        """Per owl-node: its audio senders and receivers that have PipeWire nodes (the compiler's cross-host transport)."""
        node_name = {}
        for n in self.nmos.get("nodes", []):
            st = (self.nmos.get("status") or {}).get(n["id"])
            if st and st.get("name"):
                node_name[n["id"]] = st["name"]
        dev_node = {d["id"]: d["node_id"] for d in self.nmos.get("devices", [])}
        out = {}
        for s in self.senders.values():
            host = node_name.get(dev_node.get(s["device_id"]))
            pwn = (s.get("tags") or {}).get("urn:x-owl:pipewire-node", [None])[0]
            if host and pwn and (self.flows.get(s["flow_id"]) or {}).get("format") == AUDIO:
                out.setdefault(host, {"senders": [], "receivers": []})["senders"].append(dict(s, pw_node=pwn))
        for r in self.receivers.values():
            host = node_name.get(dev_node.get(r["device_id"]))
            pwn = (r.get("tags") or {}).get("urn:x-owl:pipewire-node", [None])[0]
            if host and pwn and r.get("format") == AUDIO:
                out.setdefault(host, {"senders": [], "receivers": []})["receivers"].append(dict(r, pw_node=pwn))
        for h in out.values():
            h["senders"].sort(key=lambda x: x.get("label") or "")
            h["receivers"].sort(key=lambda x: x.get("label") or "")
        return out

    def block(self, bid):
        """A block by its id, or a device by an id it had before PipeWire renamed its node (resolve)."""
        return resolve(self.blocks, bid)

    def match_node(self, host, match):
        """D3 device blocks: the PipeWire device block on `host` whose node name matches the glob (and class), or None."""
        import fnmatch
        pat, cls = match.get("node.name"), match.get("media.class")
        kind = SHOW_CLASSES.get(cls or "") if cls else None
        for b in self.blocks:
            if b.get("source") != "pipewire" or b.get("host") != host or not b.get("node"):
                continue
            if fnmatch.fnmatch(b["node"], pat) and (kind is None or b.get("class") == kind):
                g = self.graph if host == self.cfg.name else (self.sats.get(host).graph if host in self.sats else None)
                n = g.node(b["node"]) if g else None
                return dict(b, card=(n or {}).get("props", {}).get("alsa.card") if n else None)
        return None

    def port(self, bid, pid):
        b = self.block(bid)
        if not b:
            return None, None
        for p in b["inputs"]:
            if p["id"] == pid:
                return b, dict(p, dir="in")
        for p in b["outputs"]:
            if p["id"] == pid:
                return b, dict(p, dir="out")
        return b, None

    def sender_media(self, sid):
        f = self.flows.get((self.senders.get(sid) or {}).get("flow_id")) or {}
        return "audio" if f.get("format") == AUDIO else "video" if f.get("format") in (VIDEO, MUX) else "other"

    def receiver_media(self, rid):
        fmt = (self.receivers.get(rid) or {}).get("format")
        return "audio" if fmt == AUDIO else "video" if fmt in (VIDEO, MUX) else "other"

    def public(self):
        """What the canvas gets."""
        return {"time": self.time, "error": self.error, "hub": self.cfg.name,
                # the hub itself, which is not among the blocks when it has no video: what it runs, and how its clock is
                "hub_version": VERSION, "hub_build": build_id(),
                "hub_status": summarize_status(((self.nmos or {}).get("status") or {}).get(self.cfg.node_id)),
                "satellites": {h: c.public() for h, c in self.sats.items()},
                "blocks": [{k: v for k, v in b.items() if k != "status"} | {"status": summarize_status(b.get("status"))}
                           for b in self.blocks]}


def summarize_status(st):
    if not st:
        return None
    p = st.get("ptp") or {}
    rx, tx = {}, {}
    for rid, r in (st.get("receivers") or {}).items():
        w = r.get("wire") or {}
        rx[rid] = {"active": r.get("master_enable"), "pkts_per_s": w.get("pkts_per_s"), "lost": w.get("lost_total"),
                   "rms_dbfs": w.get("rms_dbfs")}
    vid = st.get("video") or {}
    for rid, r in (vid.get("receivers") or {}).items():
        pr = r.get("process") or {}
        rx[rid] = {"active": r.get("master_enable"), "fps": pr.get("fps"), "running": pr.get("running"),
                   "lost": ((pr.get("rtp") or {}).get("lost") if pr.get("rtp") else (pr.get("srt") or {}).get("packets-received-lost")),
                   "latency_ms": (((pr.get("verify") or {}).get("latency_ms") or {}).get("recent") or {}).get("median")}
    for sid, s_ in (vid.get("senders") or {}).items():
        pr = s_.get("process") or {}
        tx[sid] = {"active": s_.get("master_enable"), "fps": pr.get("fps"), "running": pr.get("running"),
                   "callers": len(((pr.get("srt") or {}).get("callers") or [])), "codec": s_.get("codec")}
    return {"version": st.get("version"), "build": st.get("build"), "registered": st.get("registered"), "roles": st.get("roles"),
            "ptp": ptp.summary(p),
            "clock": (st.get("clock") or {}).get("ref_type"), "receivers": rx, "senders": tx}


def _log(msg):
    print(time.strftime("%H:%M:%S"), msg, flush=True)
