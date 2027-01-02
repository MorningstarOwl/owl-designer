"""A wire is a wire. The compiler turns a design (blocks + wires) into what must exist:

  procs      {block id: SPA-JSON config}           one `pipewire -c` process per processing block on the hub
  links      [{src: {node, monitor, ports}, dst: {node, ports}, wire}]   PipeWire links on the hub, node-level;
                                                   the deployer pairs the channels when both nodes exist
  patches    {receiver id: sender id}              IS-05 patches (satellite -> satellite, and the hub's transport)
  alloc      {sender id: hub receiver id}          which hub AES67 receiver carries which satellite sender
  tx_alloc   {"<host>|<source>": {sender, offset, channels}}  which channels of which of a host's AES67 senders
                                                   carry which local source
  taps       {name: {node, monitor, ports, channels, block}}   meter taps on the hub (Meter blocks)
  controls   [(node, control, value)]              live filter-chain controls at their design values
  shares     {host: share}                         D3: the same four things for every satellite with a dsp role
                                                   (blocks placed there with "host": "<satellite>"), pushed to it

Cross-host rules (a block or device port lives on one host; the hub and every dsp satellite have PipeWire graphs):
  "a host's AES67 sender"            = channels of one: a sender of N channels carries N/2 stereo sources side by side
                                       (Dante-style flows). Each distinct source gets its own channels (a source that
                                       crosses to several places uses them once; multicast fans it out), kept across
                                       deploys; a receiving machine takes the whole stream and links only those
                                       channels. Only when no channels (or no receiver at the far end) are left do
                                       sources share channels, which mixes them (warned)
  satellite output -> hub input      = a link into that satellite's AES67 sender (its share) + an IS-05 patch of a hub
                                       receiver (reused when it already carries that sender, else a free one) + a link
                                       from the receiver's node on the hub
  hub output -> satellite input      = a link into the hub's AES67 sender + a patch of that satellite's receiver (one
                                       already carrying the hub, else a free one) + a link from the receiver's node in
                                       the satellite's share
  satellite A output -> satellite B  = A's sender -> B's receiver patch, with the links on both sides in their shares
  Computer output -> Screen input    = no patch: the Screen's own process is told where the computer is and opens it
                                       (screen.py) when that source has the TV
  NMOS sender/receiver ports         = patches, as before (video wires are always patches, unicast senders aimed)
Never a transport choice for the user. Pure function of (design, inventory, block types, previous allocation): no
side effects."""
import json
import os
from urllib.parse import urlsplit

from . import blocks as B, screen as V
from .hidden import is_stand_in

NO_WIRE = object()
# the hub's original voice satellite listens here (voice.PRIMARY_PORT); a Voice assistant block on this port is the one
# behind the voice.* controls, any other port is another room's satellite (voice.VoiceSet)
VOICE_PRIMARY_PORT = int(os.environ.get("OWL_VOICE_PORT") or 10700)
MIN_LATENCY_MS, MAX_LATENCY_MS = 1.0, 500.0     # the agent's limits for a receiver's playout latency


class CompileError(Exception):
    def __init__(self, errors):
        super().__init__("; ".join(errors))
        self.errors = errors


def new_share(host, design):
    return {"design": design, "host": host, "blocks": {}, "procs": {}, "block_nodes": {}, "links": [], "taps": {}, "controls": []}


class Desired:
    def __init__(self):
        self.procs, self.links, self.patches, self.alloc, self.taps, self.controls = {}, [], {}, {}, {}, []
        self.block_nodes, self.warnings, self.errors, self.wire_impl = {}, [], [], {}
        self.block_outputs = {}      # block id -> [(port id, node, ports, monitor)] for Run-mode meters
        self.block_host = {}         # block id -> host (the hub's name or a satellite's)
        self.shares = {}             # host -> share (satellite dsp roles)
        self.wire_hosts = {}         # wire id -> [satellite hosts whose share carries links of it]
        self.devices = {}            # device blocks (engine device): block id -> {host, match, node|None, label, setup}
        self.wire_rx, self.wire_patch = {}, {}   # wire id -> hub receiver it rides on / receiver it patches
        self.wire_ends = {}          # wire id -> its two ends by label (wire_ends()), for the Network page
        self.pending = {}            # wire id -> why it is not compiled yet (a device that is absent; non-strict only)
        self.moves = []              # [{node, target, wire}]: app streams re-targeted into a block (wire "move": true)
        self.tx_alloc = {}           # "<host>|<source key>" -> {sender, offset, channels} (stable across deploys; pick_slot)
        self.voices = {}             # Voice assistant blocks (engine voice): block id -> {block, label, port, mic, reply, mic_wire, reply_wire}
        self.voice = None            # the one of them on VOICE_PRIMARY_PORT (the hub's original satellite), or None
        self.voice_wires = {}        # wire id -> the hub node it names (the assistant's listen source / reply target)
        self.screens = {}            # Screen blocks: block id -> the address of the machine they run on (tv.py listens there)
        self.picture_wires = []      # wires from a Computer block to a Screen block: nothing to link or patch
        self.rtsp_video = {}         # RTSP blocks with video: block id -> {url, path, latency_ms, codec, label} (MediaMTX)
        self.raw_patches = {}        # receiver id -> {block, path, label, latency_ms, wire}: IS-05 patch with our own SDP
        self.rx_latency = {}         # owl AES67 receiver id -> playout latency (ms) the design sets (else the node's own)
        self.streams = {}            # Stream out blocks (engine stream): block id -> {path, port, label} (HTTP on the hub)
        self.clients = {}            # Client blocks (engine client, e.g. the face): block id -> {block, label, host, nyx, params}

    def share(self, host, design_name):
        return self.shares.setdefault(host, new_share(host, design_name))

    def summary(self):
        return {"procs": sorted(self.procs), "links": self.links, "patches": self.patches, "alloc": self.alloc, "tx_alloc": self.tx_alloc,
                "taps": self.taps, "warnings": self.warnings, "wires": self.wire_impl, "moves": self.moves, "streams": self.streams,
                "shares": {h: {"blocks": sorted(s["blocks"]), "links": len(s["links"]), "taps": sorted(s["taps"])} for h, s in self.shares.items()}}


def parse_ep(ref):
    """'<block id>|<port id>' (block ids themselves contain ':' for pw:host:node and nmos:host)."""
    if not isinstance(ref, str) or "|" not in ref:
        return None, None
    b, p = ref.rsplit("|", 1)
    return b, p


def duplicate_wire_ids(design):
    """Errors for wire ids that more than one wire of the design uses: ["duplicate wire id wbv4 (a|out -> b|in and ...)"].
    The canvas never repeats one; a design edited by hand or through the API can, and then the status of one wire, its
    route on the canvas and deleting it all hit both."""
    seen, out = {}, []
    for w in (design or {}).get("wires") or []:
        wid = w.get("id") if isinstance(w, dict) else None
        if not wid:
            continue
        if wid in seen:
            out.append(f"duplicate wire id {wid} ({seen[wid]} and {w.get('from')} -> {w.get('to')})")
        else:
            seen[wid] = f"{w.get('from')} -> {w.get('to')}"
    return out


def unique_wire_ids(design):
    """-> (design, renames): a design that repeats a wire id, with each later repeat renamed ('<id>_2', '<id>_3', ...,
    never an id already in use), and [(old id, new id, "from -> to")]. The design itself is not changed; without
    repeats it is returned as it is. For a design that is already deployed: it still loads and runs (the engine
    refuses a repeat in a plan, a deploy or a draft)."""
    wires = (design or {}).get("wires") or []
    ids = [w.get("id") for w in wires if isinstance(w, dict)]
    if len(set(i for i in ids if i)) == len([i for i in ids if i]):
        return design, []
    taken, seen, renames, out = set(i for i in ids if i), set(), [], []
    for w in wires:
        wid = w.get("id") if isinstance(w, dict) else None
        if wid and wid in seen:
            n = 2
            while f"{wid}_{n}" in taken:
                n += 1
            new = f"{wid}_{n}"
            taken.add(new)
            renames.append((wid, new, f"{w.get('from')} -> {w.get('to')}"))
            w = dict(w, id=new)
        elif wid:
            seen.add(wid)
        out.append(w)
    d = dict(design, wires=out)
    sig = (design.get("canvas") or {}).get("signals")
    if isinstance(sig, dict):          # a wire drawn as a signal name: both wires were drawn that way, and stay so
        sig = dict(sig)
        for old, new, _ in renames:
            if old in sig:
                sig[new] = sig[old]
        d["canvas"] = dict(design["canvas"], signals=sig)
    return d, renames


class Slot:
    """Channels [offset, offset + width) of an AES67 sender (tx: the inventory's sender dict, with pw_node)."""

    def __init__(self, tx, offset, width):
        self.tx, self.offset, self.width = tx, offset, width

    def ports(self):
        return list(range(self.offset, self.offset + self.width))

    def span(self):
        return f"{self.offset + 1}" if self.width == 1 else f"{self.offset + 1}-{self.offset + self.width}"

    def __eq__(self, o):
        return isinstance(o, Slot) and (self.tx["id"], self.offset, self.width) == (o.tx["id"], o.offset, o.width)

    def __hash__(self):
        return hash((self.tx["id"], self.offset, self.width))


def sender_channels(tx):
    """An AES67 sender's channel count: the owl-node tag (urn:x-owl:channels), else 2 (other NMOS nodes, owl-node
    before 0.8, which only had stereo senders)."""
    try:
        return max(1, int(((tx.get("tags") or {}).get("urn:x-owl:channels") or [2])[0]))
    except (TypeError, ValueError):
        return 2


def source_key(src):
    """A local source as the sender allocation sees it: the node, monitor or not, and the channel subset."""
    ports = src.get("ports")
    return f"{src['node']}{'#mon' if src.get('monitor') else ''}" + ("" if ports is None else "[" + ",".join(map(str, ports)) + "]")


def compile_design(design, inv, types, prev_alloc=None, hub=None, strict=True, prev_tx_alloc=None):
    """strict: a device that is absent is an error (a user's Deploy). Non-strict (restore after a reboot, reconcile): its
    wires are left pending and everything else compiles; the deployer recompiles as devices appear.
    prev_alloc / prev_tx_alloc: the last deploy's hub receiver and sender allocations, kept where still possible so a
    re-deploy does not re-patch streams that did not change."""
    d = Desired()
    absent = []
    hub = hub or inv.cfg.name
    dname = design.get("name")
    prev_alloc = dict(prev_alloc or {})
    prev_tx_alloc = dict(prev_tx_alloc or {})
    sat_hosts = set(getattr(inv, "sats", {}) or {})
    blocks = {}
    # ---- processing blocks
    def addr(host):
        """The address another machine reaches this one at."""
        if host in (None, hub):
            return getattr(inv.cfg, "ip", None) or ""
        return urlsplit(getattr(inv.sats.get(host), "url", None) or "").hostname or ""

    for b in design.get("blocks") or []:
        bid = b.get("id")
        if not bid or not B.ID_RE.match(bid):
            d.errors.append(f"block id {bid!r} must match {B.ID_RE.pattern}")
            continue
        if bid in blocks:
            d.errors.append(f"duplicate block id {bid}")
            continue
        bt = types.get(b.get("type"))
        if not bt:
            d.errors.append(f"block {bid}: unknown type {b.get('type')!r}")
            continue
        bad = bt.invalid_params(b.get("params"))
        if bad:
            d.errors += [f"block {bid} ({b.get('label') or bt.label}): {m}" for m in bad]
            continue
        host = b.get("host") or hub
        if host != hub and host not in sat_hosts:
            if strict:
                d.errors.append(f"block {bid}: no satellite dsp role on {host!r} (it is down, or owl-node there predates D3)")
                continue
            absent.append(f"satellite {host} has no dsp role now")
        if bt.raw.get("hub_only") and host != hub:
            d.errors.append(f"block {bid}: a {bt.label} runs on the hub only (its output can be wired to any room)")
            continue
        ctx = bt.ctx(bid, b.get("label"), b.get("params"))
        if bt.engine == "screen":
            ctx.params["sources"] = json.dumps(V.wired(design, types, bid, addr))      # whatever a design says here, only its wires count
            ctx.params["phones"] = bool(ctx.params["phones"] and V.cast_card(design, types, bid))
        nm = bt.node_map(ctx)
        if bt.engine == "voice":
            if host != hub:
                d.errors.append(f"block {bid}: the voice assistant runs on the hub only")
                continue
            vport = int(ctx.params.get("port") or VOICE_PRIMARY_PORT)
            other = next((v for v in d.voices.values() if v["port"] == vport), None)
            if other:
                d.errors.append(f"block {bid} ({ctx.label}): Wyoming port {vport} is already {other['label']}'s; give each "
                                f"voice assistant its own port")
                continue
            aliases = [a.strip() for a in str(ctx.params.get("aliases") or "").split(",") if a.strip()]
            scope = str(ctx.params.get("scope") or "room").strip() or "room"
            d.voices[bid] = {"block": bid, "label": ctx.label, "port": vport, "area": (ctx.params.get("area") or "").strip() or None,
                             "aliases": aliases, "scope": scope,
                             "mic": None, "reply": None,
                             "mic_wire": None, "reply_wire": None}
            if bt.type == "nyx":
                # A Nyx is the house's assistant with a room: without one, "the lights" has nowhere to resolve into and
                # owl_router can only hand the agent the sentence as it was said. Deploy still runs (the assistant
                # works, she just has no room), so this is a warning, not an error.
                mine = (ctx.params.get("area") or "").strip()
                if not mine:
                    d.warnings.append(f"block {bid} ({ctx.label}): a Nyx needs an area — with none, \"the lights\" has "
                                      f"no room to mean (set Room in the block's settings)")
                    if aliases:
                        d.warnings.append(f"block {bid} ({ctx.label}): aliases ({', '.join(aliases)}) point at a room, "
                                          f"but no Room is set — nothing for them to mean")
                    if scope == "house":
                        d.warnings.append(f"block {bid} ({ctx.label}): \"all the lights reaches the house\" needs a "
                                          f"Room: without one she is not in a place that may reach")
                else:
                    twin = next((v for v in d.voices.values() if v["area"] and v["area"].lower() == mine.lower()
                                 and v["block"] != bid), None)
                    if twin:
                        d.warnings.append(f"block {bid} ({ctx.label}): {twin['label']} is already the Nyx in "
                                          f"{twin['area']} — two assistants listening in one room")
                # one word, two rooms: whichever satellite owl_router happens to see first would win
                for other in list(d.voices.values()):
                    shared = set(aliases) & set(other.get("aliases") or [])
                    if other["block"] != bid and shared:
                        d.warnings.append(f"block {bid} ({ctx.label}): {', '.join(sorted(shared))} already means "
                                          f"{other.get('area') or other.get('label') or other['block']}")
            if vport == VOICE_PRIMARY_PORT:
                d.voice = d.voices[bid]
        blocks[bid] = {"type": bt, "ctx": ctx, "nodes": nm, "ports": bt.ports(ctx.params), "host": host}
        d.block_host[bid] = host
        if bt.engine == "voice":
            continue
        if bt.engine == "client":
            # A client is a program that belongs to a block but runs elsewhere (the face on parliament's screen): no
            # nodes, no process on the hub. It asks /api/dsp/client what it should be, and the deployed design answers —
            # `nyx` names the assistant it belongs to, and everything else is the block's own parameters.
            d.clients[bid] = {"block": bid, "label": ctx.label, "host": host,
                              "nyx": (ctx.params.get("nyx") or "").strip() or None,
                              "params": dict(ctx.params)}
            continue
        if bt.engine == "computer":
            # a computer elsewhere that sends its picture when a Screen asks: nothing runs here for it
            if not ctx.params["address"]:
                d.warnings.append(f"block {bid} ({ctx.label}): no address yet, so no screen can show it")
            continue
        if bt.engine == "phone":
            if host != hub:
                d.errors.append(f"block {bid}: a Nyx phone runs on the hub only (its output can be wired to any room)")
                continue
            d.procs[bid] = bt.render_conf(ctx)          # phone_audio.py: the socket and the two pipe-tunnel nodes
            d.block_nodes[bid] = bt.node_names(ctx)
            d.block_outputs[bid] = []
            continue
        if bt.engine == "device":
            m = inv.match_node(host, bt.match) if hasattr(inv, "match_node") else None
            d.devices[bid] = {"host": host, "match": bt.match, "node": m["node"] if m else None, "label": ctx.label,
                              "card": (m or {}).get("card"), "setup": bt.setup_cmds(ctx, (m or {}).get("card")), "params": ctx.params}
            blocks[bid]["device"] = d.devices[bid]
            continue
        if bt.engine == "rtsp":
            if host != hub:
                d.errors.append(f"block {bid}: an RTSP source runs on the hub only")
                continue
            url = str(ctx.params.get("url") or "").strip()
            if is_stand_in(url):            # a design from another hub: what it holds is a stand-in only that hub can turn back
                url = ctx.params["url"] = ""
                d.warnings.append(f"block {bid} ({ctx.label}): this hub does not know the camera's link; paste it again")
            elif not url:
                d.warnings.append(f"block {bid} ({ctx.label}): no RTSP URL yet")
            elif not url.startswith(("rtsp://", "rtsps://")):
                d.errors.append(f"block {bid} ({ctx.label}): the URL must start with rtsp:// or rtsps://")
                continue
            conf = bt.render_conf(ctx)
            if conf:
                d.procs[bid] = conf
            d.block_nodes[bid] = bt.node_names(ctx)
            if url and ctx.params.get("video"):
                d.rtsp_video[bid] = {"url": url, "path": f"owl-cam-{bid}", "latency_ms": int(ctx.params.get("latency_ms") or 200),
                                     "codec": ctx.params.get("video_codec") or "auto", "label": ctx.label}
            d.block_outputs[bid] = [(pid, nm[pid]["node"], nm[pid].get("ports"), False) for pid in nm if conf]
            continue
        if bt.engine == "stream":
            if host != hub:
                d.errors.append(f"block {bid}: a Stream out block runs on the hub only")
                continue
            path = B.stream_path(ctx.params.get("path"), bid)
            port = int(ctx.params.get("port") or 8370)
            if path is None:
                d.errors.append(f"block {bid} ({ctx.label}): the stream name may hold only letters, digits, - and _")
                continue
            clash = next((o for o, v in d.streams.items() if v["port"] == port), None)
            if clash:
                d.errors.append(f"block {bid} ({ctx.label}): port {port} is already the port of Stream out {clash}")
                continue
            d.streams[bid] = {"path": path, "port": port, "label": ctx.label}
            d.procs[bid] = bt.render_conf(ctx)
            d.block_nodes[bid] = bt.node_names(ctx)
            d.block_outputs[bid] = []
            continue
        if bt.engine == "screen":
            other = next((o for o, b_ in blocks.items() if o != bid and b_["type"].engine == "screen" and b_["host"] == host), None)
            if other:
                d.errors.append(f"block {bid} ({ctx.label}): {host} already has a Screen block, {other}")
                continue
            d.screens[bid] = addr(host)
        if bt.engine in B.LISTENERS:
            port = int(ctx.params["port"])
            clash = next((o for o, b_ in blocks.items() if o != bid and b_["type"].engine in B.LISTENERS and b_["host"] == host
                          and int(b_["ctx"].params["port"]) == port), None)
            if clash:
                d.errors.append(f"block {bid} ({ctx.label}): port {port} on {host} is already the port of {blocks[clash]['type'].label} {clash}")
                continue
        if host == hub:
            if bt.engine in B.NODE_ENGINES:
                d.procs[bid] = bt.render_conf(ctx)
                d.controls += bt.controls(ctx)
                for l in bt.internal(ctx):
                    d.links.append(dict(l, wire=f"{bid}:internal"))
            d.block_nodes[bid] = bt.node_names(ctx)
        elif host in sat_hosts:
            sh = d.share(host, dname)
            sh["blocks"][bid] = {"type": bt.type, "label": ctx.label, "params": ctx.params}
            if bt.engine in B.NODE_ENGINES:
                sh["procs"][bid] = bt.render_conf(ctx)
                sh["controls"] += [list(c) for c in bt.controls(ctx)]
                for l in bt.internal(ctx):
                    sh["links"].append(dict(l, wire=f"{bid}:internal"))
            sh["block_nodes"][bid] = bt.node_names(ctx)
        d.block_outputs[bid] = [(pid, nm[pid]["node"], nm[pid].get("ports"), bool(nm[pid].get("monitor"))) for pid in nm if nm[pid]["dir"] == "out"]
    # wires are known by their id (status, the canvas, deleting one): two wires with one id are refused like two blocks
    for c in d.clients.values():
        if not c["nyx"]:
            d.warnings.append(f"block {c['block']} ({c['label']}): a face with no Nyx follows nothing — name the "
                              f"assistant it belongs to (its Nyx in this design)")
        elif c["nyx"] not in blocks:
            d.errors.append(f"block {c['block']} ({c['label']}): it follows {c['nyx']}, which is not a block of this design")
        elif c["nyx"] not in d.voices:
            d.errors.append(f"block {c['block']} ({c['label']}): it follows {c['nyx']}, which is not a Nyx (a voice block)")
    d.errors += duplicate_wire_ids(design)

    def endpoint(ref, role):
        """-> dict(kind=pw|nmos_tx|nmos_rx|meter, host, ...), or None with an error recorded."""
        bid, pid = parse_ep(ref)
        if bid is None:
            d.errors.append(f"wire {role} {ref!r}: expected '<block id>|<port id>'")
            return None
        if bid in blocks:
            bk = blocks[bid]
            ports = bk["ports"]["outputs" if role == "from" else "inputs"]
            port = next((p for p in ports if p["id"] == pid), None)
            if not port:
                d.errors.append(f"wire {role} {ref}: block {bid} has no {'output' if role == 'from' else 'input'} {pid!r}")
                return None
            if bk["host"] != hub and bk["host"] not in sat_hosts:
                absent.append(f"satellite {bk['host']} (block {bid}) has no dsp role now")
                return None
            if bk["type"].engine == "device":
                dv = bk["device"]
                if not dv["node"]:
                    absent.append(f"device {dv['label']} ({bk['type'].label}) is not plugged in on {bk['host']} (no node matching {dv['match'].get('node.name')})")
                    return None
                return {"kind": "pw", "node": dv["node"], "monitor": False, "ports": None, "media": "audio", "channels": port["channels"],
                        "device": dv["label"], "host": bk["host"], "block": None}
            if bk["type"].engine == "computer":
                return {"kind": "picture", "block": bid, "media": "video", "host": hub, "label": bk["ctx"].label}
            if bk["type"].engine == "cast" and port.get("media") == "video":
                return {"kind": "cast_picture", "block": bid, "media": "video", "host": bk["host"], "label": bk["ctx"].label}
            if bk["type"].engine == "screen" and port.get("media") == "video":
                return {"kind": "picture" if role == "from" else "screen", "screen": True, "block": bid, "port": pid, "media": "video", "host": bk["host"], "label": bk["ctx"].label}
            if bk["type"].engine == "voice":
                return {"kind": "voice", "port": pid, "block": bid, "media": "audio", "channels": port["channels"], "host": hub}
            if bk["type"].engine == "rtsp":
                p_ = bk["ctx"].params
                if port.get("media") == "video":
                    if not p_.get("video"):
                        d.errors.append(f"wire {role} {ref}: {bk['ctx'].label} has its video switched off")
                        return None
                    return {"kind": "rtsp_video", "block": bid, "media": "video", "host": hub, "label": bk["ctx"].label}
                if not (p_.get("audio") and str(p_.get("url") or "").strip()):
                    d.errors.append(f"wire {role} {ref}: {bk['ctx'].label} pulls no audio (audio off or no URL)")
                    return None
            n = bk["nodes"][pid]
            if bk["type"].engine == "meter":
                return {"kind": "meter", "block": bid, "node": n["node"], "channels": port["channels"], "media": "audio", "host": bk["host"]}
            return {"kind": "pw", "node": n["node"], "monitor": bool(n.get("monitor")), "ports": n.get("ports"), "media": "audio",
                    "channels": port["channels"], "block": bid, "host": bk["host"]}
        if bid.startswith("pw:") and bid.split(":")[1] not in sat_hosts | {hub} and not inv.block(bid):
            msg = f"no device {bid} (satellite {bid.split(':')[1]} has no dsp role now, or is down)"
            if strict:
                d.errors.append(f"wire {role} {ref}: {msg}")
            else:
                absent.append(msg)
            return None
        blk, port = inv.port(bid, pid)
        if not blk:
            msg = f"no device {bid} in the inventory (unplugged, an app not running, or a satellite that is down)"
            if strict:
                d.errors.append(f"wire {role} {ref}: {msg}")
            else:
                absent.append(msg)
            return None
        if not port or port["dir"] != ("out" if role == "from" else "in"):
            d.errors.append(f"wire {role} {ref}: device {blk['label']} has no {'output' if role == 'from' else 'input'} {pid!r}")
            return None
        if "pw" in port:
            return {"kind": "pw", "node": port["pw"]["node"], "monitor": bool(port["pw"].get("monitor")), "ports": None,
                    "media": "audio", "channels": port["channels"], "device": blk["label"], "app": blk.get("class") == "app-out",
                    "host": blk["host"]}
        if "sap" in port:                      # a third-party AES67 stream announced over SAP (sap.py)
            sp = port["sap"]
            return {"kind": "sap_tx", "sender": f"sap:{sp['stream']}", "sdp": sp["sdp"], "ports": sp.get("ports"),
                    "media": "audio", "channels": port["channels"], "label": f"{blk['label']}" + (
                        f" ({port['label']})" if sp.get("ports") is not None else ""), "host": None}
        if "nmos" in port:
            if role == "from":
                return {"kind": "nmos_tx", "sender": port["nmos"]["sender"], "media": port["media"], "host": blk["host"],
                        "label": port["label"], "media_type": port.get("media_type"), "is_hub": blk.get("is_hub"),
                        "pw_node": port["nmos"].get("pw_node")}
            return {"kind": "nmos_rx", "receiver": port["nmos"]["receiver"], "media": port["media"], "host": blk["host"],
                    "label": port["label"], "media_types": port.get("media_types"), "is_hub": blk.get("is_hub"),
                    "pw_node": port["nmos"].get("pw_node")}
        d.errors.append(f"wire {role} {ref}: port has no transport")
        return None

    hub_rx_pool = {r["id"]: r for r in inv.hub_receivers}
    used_rx = set()
    screen_inputs, bk_screen = set(), types.get("screen")
    sap_sdp = {}                 # "sap:<stream>" -> {sdp, label}: receivers patched with an announced SDP, no NMOS sender

    def set_patch(rid, sender_id, wid):
        """A receiver's source: an NMOS sender (d.patches) or an announced stream (d.raw_patches, our own SDP)."""
        if sender_id in sap_sdp:
            d.raw_patches[rid] = dict(sap_sdp[sender_id], wire=wid)
        else:
            d.patches[rid] = sender_id
    transport = getattr(inv, "node_transport", {}) or {}

    def alloc_receiver(sender_id, wire_id):
        if sender_id in d.alloc:
            return d.alloc[sender_id]
        cands = []
        if prev_alloc.get(sender_id) in hub_rx_pool and prev_alloc[sender_id] not in used_rx:
            cands.append(prev_alloc[sender_id])                                   # keep what the last deploy used
        for r in hub_rx_pool.values():
            if r["id"] in used_rx:
                continue
            sub = r.get("subscription") or {}
            if sub.get("active") and sub.get("sender_id") == sender_id:
                cands.append(r["id"])                                              # already carries it: adopt
        held = {rid for sid, rid in prev_alloc.items() if sid != sender_id}   # the last deploy's, for other senders
        for r in sorted(hub_rx_pool.values(), key=lambda r: r["id"] in held):
            sub = r.get("subscription") or {}
            if r["id"] not in used_rx and not sub.get("active"):
                cands.append(r["id"])                                              # free (others' previous last)
        busy = []
        for r in hub_rx_pool.values():
            sub = r.get("subscription") or {}
            if r["id"] not in used_rx and sub.get("active") and sub.get("sender_id") not in d.alloc:
                busy.append(r["id"])                                               # carrying something not in the design
        if not cands and not busy:
            d.errors.append(f"wire {wire_id}: no free AES67 receiver on the hub for this sender (add one: install.sh --rx)")
            return None
        if not cands:
            cands = busy
            r = hub_rx_pool[busy[0]]
            d.warnings.append(f"wire {wire_id}: hub receiver {r.get('label')} is re-targeted from "
                              f"{(r.get('subscription') or {}).get('sender_id')}")
        rid = cands[0]
        d.alloc[sender_id] = rid
        used_rx.add(rid)
        set_patch(rid, sender_id, wire_id)
        return rid

    rx_sources = {}
    # AES67 sender nodes a wire of the design feeds directly (a satellite's sender shown as a device block): the
    # allocation leaves those alone, or a compiled wire would be mixed into a stream the user wired by hand
    explicit_tx = set()
    for w in design.get("wires") or []:
        b_, _ = parse_ep(w.get("to"))
        if b_ and b_.startswith("pw:") and b_.count(":") >= 2:
            dev = inv.block(b_) if hasattr(inv, "block") else None
            explicit_tx.add((dev or {}).get("node") or b_.split(":", 2)[2])
    tx_by_src = {}               # host -> {source key: Slot}
    tx_chan = {}                 # host -> {sender id: [source key or None per channel]}
    tx_dst = {}                  # sender id -> the far-end hosts it carries to in this design
    # nodes on Wi-Fi (their agent reports link: wifi): a sender aimed at one goes unicast only while that node is its
    # only listener (deploy._wifi_targets), so a stream for it gets a sender of its own when there is one
    nm = getattr(inv, "nmos", None)
    nm_status = (nm.get("status") or {}) if isinstance(nm, dict) else {}
    wifi_hosts = {st.get("name") for st in nm_status.values() if isinstance(st, dict) and st.get("link") == "wifi"}

    def sender_pool(host):
        """The host's AES67 senders (with their PipeWire node as pw_node and channel count), in a stable order."""
        if host == hub:
            txs = [dict(t, pw_node=(t.get("tags") or {}).get("urn:x-owl:pipewire-node", [None])[0]) for t in inv.hub_senders]
        else:
            txs = list((transport.get(host) or {}).get("senders") or [])
        txs = [dict(t, channels=sender_channels(t)) for t in txs if t.get("pw_node")]
        return sorted(txs, key=lambda t: (t.get("label") or "", t["id"]))

    def rx_free(dst_host):
        """Whether dst_host still has an AES67 receiver for one more sender (None: no receiver needed, e.g. a wire
        straight into an NMOS receiver)."""
        if dst_host is None:
            return True
        if dst_host == hub:
            return any(r not in used_rx for r in hub_rx_pool)
        return any(r["id"] not in rx_sources for r in (transport.get(dst_host) or {}).get("receivers") or [])

    def rx_has(dst_host, sender_id):
        if dst_host is None:
            return False
        if dst_host == hub:
            return sender_id in d.alloc
        return any(rx_sources.get(r["id"]) == sender_id for r in (transport.get(dst_host) or {}).get("receivers") or [])

    def prev_slot(host, key):
        v = prev_tx_alloc.get(f"{host}|{key}")
        if isinstance(v, str):                       # 0.7.3 stored a bare sender id (a whole stereo sender)
            return {"sender": v, "offset": 0, "channels": None}
        return v if isinstance(v, dict) else None

    def pick_slot(host, src, wid, dst_host=None, whole=False):
        """The channels of one of `host`'s AES67 senders that carry `src` (a local source) off the machine -> Slot, or
        None with an error. A sender of N channels carries N/2 stereo sources side by side (a receiver takes the whole
        stream and links only that source's channels), like a Dante flow. In order of preference: this source's slot
        from the last deploy (no re-patch), channels in a sender `dst_host` already receives (no new receiver), channels
        in a sender that is in use (packing), a free sender. Channels shared with another source (they mix) only when
        nothing fits. whole: the far end is an NMOS receiver that plays the stream from its first channel (third-party
        gear), so the source must start at channel 1."""
        pool = [t for t in sender_pool(host) if t["pw_node"] not in explicit_tx]
        if not pool:
            d.errors.append(f"wire {wid}: {host} has no AES67 sender to carry this (install.sh --tx there)")
            return None
        key = source_key(src)
        mine, chans = tx_by_src.setdefault(host, {}), tx_chan.setdefault(host, {})
        if key in mine:
            sl = mine[key]
            tx_dst.setdefault(sl.tx["id"], set()).add(dst_host)
            if whole and sl.offset:
                d.warnings.append(f"wire {wid}: {key} is on channels {sl.span()} of AES67 sender {sl.tx.get('label')}; "
                                  f"{dst_host or 'the receiver'} gets the whole stream and may play channels 1-2 instead")
            return sl
        for t in pool:
            chans.setdefault(t["id"], [None] * t["channels"])
        w = max(1, int(src.get("channels") or 2))
        mine_before = prev_slot(host, key)
        held = {}                                   # sender id -> channels the last deploy gave other sources
        for k, v in prev_tx_alloc.items():
            if k.startswith(host + "|") and k != f"{host}|{key}":
                pv = prev_slot(host, k.split("|", 1)[1])
                if pv and pv.get("sender"):
                    held.setdefault(pv["sender"], set()).update(range(pv.get("offset") or 0, (pv.get("offset") or 0) + (pv.get("channels") or 2)))
        cands = []
        for order, t in enumerate(pool):
            occ, cap = chans[t["id"]], t["channels"]
            width = min(w, cap)
            has = rx_has(dst_host, t["id"])
            if not has and not rx_free(dst_host):
                continue                            # the far end could not receive one more sender
            offs = [0] if whole else range(0, cap - width + 1, width)
            for off in offs:
                if any(occ[c] is not None for c in range(off, off + width)):
                    continue
                own = bool(mine_before and mine_before.get("sender") == t["id"] and (mine_before.get("offset") or 0) == off)
                taken = bool(held.get(t["id"], set()) & set(range(off, off + width)))
                used = any(x is not None for x in occ)
                # a Wi-Fi node and another machine on one sender keep it multicast, which Wi-Fi mostly loses: avoid
                # that before anything else (even keeping the last deploy's slot), but share rather than fail
                others = tx_dst.get(t["id"], set()) - {dst_host}
                mixes_wifi = bool(others) and (dst_host in wifi_hosts or bool(others & wifi_hosts))
                cands.append(((mixes_wifi, not own, taken, not has, not used, order, off), t, off, width))
        if cands:
            _, tx, off, width = min(cands, key=lambda c: c[0])
            if width < w:
                d.warnings.append(f"wire {wid}: {key} has {w} channels but AES67 sender {tx.get('label')} carries {width}: "
                                  f"only the first {width} cross to the other machine")
            sl = Slot(tx, off, width)
            for c in sl.ports():
                chans[tx["id"]][c] = key
        else:
            # nothing fits: share the channels of a source already on a sender (prefer one dst_host receives); they mix
            others = [o for o in mine.values()]
            if not others:
                tx = pool[0]
                sl = Slot(tx, 0, min(w, tx["channels"]))
                d.warnings.append(f"wire {wid}: {dst_host} has no free AES67 receiver for {host}'s sender "
                                  f"(install.sh --rx there adds one); a receiver there is re-targeted")
            else:
                sl = next((o for o in others if rx_has(dst_host, o.tx["id"])), others[0])
                full = all(all(x is not None for x in chans[t["id"]]) for t in pool)
                why = (f"every channel of {host}'s AES67 senders is in use (more channels: --tx '<label>|channels=8', or "
                       f"another --tx)") if full else f"{dst_host} has no free AES67 receiver (install.sh --rx there adds one)"
                d.warnings.append(f"wire {wid}: {key} shares channels {sl.span()} of AES67 sender {sl.tx.get('label')} with "
                                  f"{', '.join(sorted({k for k, o in mine.items() if o == sl}))}: {why}; whoever receives "
                                  f"them hears the sum")
        mine[key] = sl
        tx_dst.setdefault(sl.tx["id"], set()).add(dst_host)
        d.tx_alloc[f"{host}|{key}"] = {"sender": sl.tx["id"], "offset": sl.offset, "channels": sl.width}
        return sl

    def sat_receiver(host, sender_id, wid):
        """A receiver on `host` for sender_id: one already carrying it (in this design or live), else a free one."""
        rxs = (transport.get(host) or {}).get("receivers") or []
        for r in rxs:
            if rx_sources.get(r["id"]) == sender_id:
                return r
        for r in rxs:
            if r["id"] not in rx_sources and ((r.get("subscription") or {}).get("sender_id") == sender_id and (r.get("subscription") or {}).get("active")):
                return r
        for r in rxs:
            if r["id"] not in rx_sources and not (r.get("subscription") or {}).get("active"):
                return r
        for r in rxs:
            if r["id"] not in rx_sources:
                d.warnings.append(f"wire {wid}: receiver {r.get('label')} on {host} is re-targeted")
                return r
        d.errors.append(f"wire {wid}: no free AES67 receiver on {host} (install.sh --rx there)")
        return None

    def local_link(host, src, dst, wid):
        """A PipeWire link (or meter tap) on one host: the hub's lists or the host's share."""
        if dst["kind"] == "meter":
            tap = {"node": src["node"], "monitor": src.get("monitor", False), "ports": src.get("ports"),
                   "channels": src.get("channels") or 2, "block": dst["block"], "tap_node": dst["node"]}
            if host == hub:
                d.taps[dst["block"]] = tap
            else:
                d.share(host, dname)["taps"][dst["block"]] = tap
                d.wire_hosts.setdefault(wid, []).append(host)
            return f"meter tap on {src['node']}" + ("" if host == hub else f" ({host})")
        link = {"src": {"node": src["node"], "monitor": src.get("monitor", False), "ports": src.get("ports")},
                "dst": {"node": dst["node"], "ports": dst.get("ports")}, "wire": wid}
        if host == hub:
            d.links.append(link)
        else:
            d.share(host, dname)["links"].append(link)
            d.wire_hosts.setdefault(wid, []).append(host)
        return f"PipeWire link {src['node']} -> {dst['node']}" + ("" if host == hub else f" ({host})")

    def into_sender(host, src, wid, dst_host=None, whole=False):
        """src (on `host`) -> its channels of one of that host's AES67 senders -> (Slot, implementation) or (None, None)."""
        sl = pick_slot(host, src, wid, dst_host, whole)
        if not sl:
            return None, None
        impl = local_link(host, src, {"kind": "pw", "node": sl.tx["pw_node"], "ports": sl.ports()}, wid)
        return sl, impl + f" ({'hub ' if host == hub else ''}AES67 sender {sl.tx.get('label')}, channel{'' if sl.width == 1 else 's'} {sl.span()})"

    def from_hub_receiver(sender_id, dst, wid, src_label, src_host, ports=None):
        """ports: the sender's channels this wire carries (its slot); None = the whole stream."""
        rid = alloc_receiver(sender_id, wid)
        if not rid:
            return None
        rxn = (hub_rx_pool[rid].get("tags") or {}).get("urn:x-owl:pipewire-node", [None])[0]
        d.wire_rx[wid] = rid
        d.wire_patch[wid] = rid
        impl = [f"IS-05 patch hub receiver {hub_rx_pool[rid].get('label')} <- {src_label} ({src_host})"]
        impl.append(local_link(hub, {"kind": "pw", "node": rxn, "monitor": False, "ports": ports}, dst, wid))
        return impl

    def from_sat_receiver(host, sender_id, dst, wid, src_label, src_host, ports=None):
        rx = sat_receiver(host, sender_id, wid)
        if not rx:
            return None
        rx_sources[rx["id"]] = sender_id
        set_patch(rx["id"], sender_id, wid)
        d.wire_patch[wid] = rx["id"]
        impl = [f"IS-05 patch {rx.get('label')} ({host}) <- {src_label} ({src_host})"]
        impl.append(local_link(host, {"kind": "pw", "node": rx["pw_node"], "monitor": False, "ports": ports}, dst, wid))
        return impl

    def voice_wire(wid, src, dst):
        """A wire into the assistant's listen input or out of its reply output: no link of ours; it names the node the
        satellite records from (pw-record --target) or plays its answers into (pw-play --target)."""
        v = d.voices[dst["block"] if dst["kind"] == "voice" else src["block"]]
        who = f"the voice assistant {v['label']}" if len(d.voices) > 1 else "the voice assistant"
        if dst["kind"] == "voice":
            if src["kind"] != "pw" or src.get("host") != hub:
                raise CompileError([f"wire {wid}: {who} listens to a PipeWire source on the hub (a mic, the AEC's clean mic; for a "
                                     f"mic on another machine, wire it into an AEC on the hub)"])
            if src.get("monitor"):
                raise CompileError([f"wire {wid}: {who} cannot listen to a speaker's monitor; wire a mic or the AEC's clean mic"])
            if v["mic"]:
                raise CompileError([f"wire {wid}: {who} already listens to {v['mic']} (wire {v['mic_wire']}); it has one listen wire"])
            v["mic"], v["mic_wire"] = src["node"], wid
            d.voice_wires[wid] = src["node"]
            return f"{who} listens to {src['node']} (pw-record while the mic is live)"
        if dst["kind"] != "pw" or dst.get("host") != hub:
            raise CompileError([f"wire {wid}: {who}'s reply goes to a PipeWire input on the hub (the ducker's sidechain, a speaker, "
                                 f"or a block on the hub wired on to another room)"])
        if v["reply"]:
            raise CompileError([f"wire {wid}: {who} already replies into {v['reply']} (wire {v['reply_wire']}); it has one reply wire"])
        v["reply"], v["reply_wire"] = dst["node"], wid
        d.voice_wires[wid] = dst["node"]
        return f"{who}'s replies play into {dst['node']}"

    def latency_of(obj, what):
        v = obj.get("latency_ms")
        if v in (None, ""):
            return None
        try:
            v = float(v)
        except (TypeError, ValueError):
            d.errors.append(f"{what}: latency_ms {v!r} is not a number")
            return None
        if not MIN_LATENCY_MS <= v <= MAX_LATENCY_MS:
            d.errors.append(f"{what}: latency_ms {v:g} is outside {MIN_LATENCY_MS:g}..{MAX_LATENCY_MS:g} ms")
            return None
        return v
    design_latency = latency_of(design, "design")
    wire_latency = {}
    for w in design.get("wires") or []:
        wid = w.get("id") or f"{w.get('from')}->{w.get('to')}"
        wire_latency[wid] = latency_of(w, f"wire {wid}")
        del absent[:]
        src, dst = endpoint(w.get("from"), "from"), endpoint(w.get("to"), "to")
        if not src or not dst:
            if absent and not strict:
                d.pending[wid] = "; ".join(absent)
            elif absent:
                d.errors.append(f"wire {wid}: " + "; ".join(absent))
            continue
        if src["media"] != dst["media"] and src["media"] != "other" and dst["media"] != "other":
            d.errors.append(f"wire {wid}: {src['media']} into {dst['media']}")
            continue
        sh, dh = src.get("host"), dst.get("host")
        impl = []
        sc, dc = src.get("channels"), dst.get("channels")
        bk = blocks.get(dst.get("block")) or {}
        if (bk.get("type") is not None and bk["type"].type == "aec" and parse_ep(w.get("to"))[1] == "mic"
                and sc and dc and sc != dc and sc in (1, 2)):
            d.warnings.append(f"wire {wid}: {src.get('device') or src['node']} is a {sc}-channel mic but {bk['ctx'].label}'s "
                              f"Mic channels is {dc}: set it to {sc}")
        try:
            if src["kind"] == "cast_picture" or dst["kind"] == "screen" and dst["port"] == "cast":
                if dst["kind"] != "screen" or dst["port"] != "cast":
                    raise CompileError([f"wire {wid}: {src['label']}'s picture goes into the Nyx cast input of a Screen block"])
                if src["kind"] != "cast_picture":
                    raise CompileError([f"wire {wid}: the Nyx cast input of {dst['label']} takes the picture of a Nyx cast block only"])
                if src["host"] != dst["host"]:
                    raise CompileError([f"wire {wid}: a phone sends its picture straight to the TV's machine: {dst['label']} needs a Nyx cast block on {dst['host']}, and {src['label']} is on {src['host']}"])
                if (dst["block"], "cast") in screen_inputs:
                    raise CompileError([f"wire {wid}: {dst['label']} already takes the casts of another Nyx cast block"])
                screen_inputs.add((dst["block"], "cast"))
                if dst["host"] != hub:
                    d.wire_hosts.setdefault(wid, []).append(dst["host"])
                d.wire_impl[wid] = [f"phones may put their screen on {dst['label']}; the picture comes straight to {dst['host']}"]
                d.picture_wires.append(wid)
                continue
            if src["kind"] == "picture" or dst["kind"] == "screen":
                if dst["kind"] != "screen":
                    raise CompileError([f"wire {wid}: {src['label']}'s picture goes into a Screen block"])
                if src["kind"] not in ("picture", "rtsp_video"):
                    raise CompileError([f"wire {wid}: {dst['label']}'s picture inputs take computers, cameras and other screens"])
                if src.get("screen"):
                    if src["block"] == dst["block"]:
                        raise CompileError([f"wire {wid}: {dst['label']} cannot show itself"])
                    if any(str(w_.get("to")).startswith(src["block"] + "|in") and blocks.get(parse_ep(w_.get("from"))[0], {}).get("type") is bk_screen
                           for w_ in design.get("wires") or [] if isinstance(w_, dict)):
                        raise CompileError([f"wire {wid}: {src['label']} shows another screen itself; wire {dst['label']} to that one"])
                if src["kind"] == "rtsp_video" and src["block"] not in d.rtsp_video:
                    d.warnings.append(f"wire {wid}: {src['label']} has no RTSP URL yet, so {dst['label']} cannot show it")
                if (dst["block"], dst["port"]) in screen_inputs:
                    raise CompileError([f"wire {wid}: input {dst['port'][2:]} of {dst['label']} already has another source"])
                screen_inputs.add((dst["block"], dst["port"]))
                if dst["host"] != hub:
                    d.wire_hosts.setdefault(wid, []).append(dst["host"])
                d.wire_impl[wid] = [f"{dst['host']} opens {src['label']} itself while {dst['label']} shows it"]
                d.picture_wires.append(wid)
                continue
            if src["kind"] == "rtsp_video":
                if dst["kind"] != "nmos_rx" or dst["media"] != "video":
                    raise CompileError([f"wire {wid}: a camera's video goes to a video receiver (an SRT receiver of a node)"])
                if dst["receiver"] in rx_sources or dst["receiver"] in d.raw_patches:
                    raise CompileError([f"wire {wid}: receiver {dst['label']} already has another source"])
                v = d.rtsp_video.get(src["block"])
                if not v:
                    raise CompileError([f"wire {wid}: {src['label']} has no RTSP URL yet"])
                d.raw_patches[dst["receiver"]] = dict(v, block=src["block"], wire=wid)
                d.wire_patch[wid] = dst["receiver"]
                impl.append(f"MediaMTX pulls {src['label']} (path {v['path']}); IS-05 patch {dst['label']} ({dst['host']}) "
                            f"<- SRT read:{v['path']} on the hub (MPEG-TS)")
                d.wire_impl[wid] = impl
                continue
            if src["kind"] == "sap_tx":
                sap_sdp[src["sender"]] = {"sdp": src["sdp"], "label": src["label"], "stream": src["sender"][4:]}
                if dst["kind"] in ("pw", "meter"):
                    dh_ = dst.get("host")
                    if dh_ == hub:
                        i2 = from_hub_receiver(src["sender"], dst, wid, src["label"], "AES67/SAP", src.get("ports"))
                    else:
                        i2 = from_sat_receiver(dh_, src["sender"], dst, wid, src["label"], "AES67/SAP", src.get("ports"))
                    if i2 is None:
                        continue
                    impl += i2
                elif dst["kind"] == "nmos_rx" and dst["media"] == "audio":
                    if rx_sources.get(dst["receiver"], src["sender"]) != src["sender"]:
                        raise CompileError([f"wire {wid}: receiver {dst['label']} already has another source"])
                    if src.get("ports") is not None:
                        d.warnings.append(f"wire {wid}: {dst['label']} gets the whole stream {src['label']}, not only "
                                          f"those channels (an NMOS receiver plays a stream as it is)")
                    rx_sources[dst["receiver"]] = src["sender"]
                    set_patch(dst["receiver"], src["sender"], wid)
                    d.wire_patch[wid] = dst["receiver"]
                    impl.append(f"IS-05 patch {dst['label']} ({dst['host']}) <- {src['label']} (AES67/SAP, announced SDP)")
                else:
                    raise CompileError([f"wire {wid}: an AES67 stream goes into an audio input or an AES67 receiver"])
                d.wire_impl[wid] = impl
                continue
            if dst["kind"] == "voice" or src["kind"] == "voice":
                impl.append(voice_wire(wid, src, dst))
                d.wire_impl[wid] = impl
                continue
            if src["kind"] == "pw" and dst["kind"] in ("pw", "meter"):
                if sh == dh:                                                     # one host: a link or a tap
                    impl.append(local_link(sh, src, dst, wid))
                    if w.get("move"):
                        if sh != hub:
                            raise CompileError([f"wire {wid}: stream moves work on the hub only (satellites have no WirePlumber hook yet)"])
                        if not src.get("app"):
                            raise CompileError([f"wire {wid}: only an application's stream can be moved (the source is {src.get('device') or src['node']})"])
                        if dst.get("block") is None:
                            raise CompileError([f"wire {wid}: a stream can only be moved into a processing block"])
                        d.links[-1]["wp"] = True          # WirePlumber makes these links when it moves the stream
                        d.moves.append({"node": src["node"], "target": dst["node"], "wire": wid})
                        impl.append(f"move the stream: target.object = {dst['node']} (WirePlumber takes {src['node']} off its current output; it falls back when the block is gone)")
                elif sh != hub and dh == hub:                                    # satellite -> hub
                    sl, i1 = into_sender(sh, src, wid, hub)
                    if not sl:
                        continue
                    i2 = from_hub_receiver(sl.tx["id"], dst, wid, src.get("device") or src["node"], sh, sl.ports())
                    if i2 is None:
                        continue
                    impl += [i1] + i2
                elif sh == hub and dh != hub:                                    # hub -> satellite
                    sl, i1 = into_sender(hub, src, wid, dh)
                    if not sl:
                        continue
                    impl.append(i1)
                    i2 = from_sat_receiver(dh, sl.tx["id"], dst, wid, sl.tx.get("label"), hub, sl.ports())
                    if i2 is None:
                        continue
                    impl += i2
                else:                                                            # satellite A -> satellite B
                    sl, i1 = into_sender(sh, src, wid, dh)
                    if not sl:
                        continue
                    i2 = from_sat_receiver(dh, sl.tx["id"], dst, wid, src.get("device") or src["node"], sh, sl.ports())
                    if i2 is None:
                        continue
                    impl += [i1] + i2
            elif src["kind"] == "nmos_tx" and dst["kind"] in ("pw", "meter"):
                if src["media"] != "audio":
                    raise CompileError([f"wire {wid}: a video sender cannot feed an audio input"])
                if dh == hub:
                    i2 = from_hub_receiver(src["sender"], dst, wid, src["label"], src["host"])
                    if i2 is None:
                        continue
                    impl += i2
                elif dh == src["host"]:
                    raise CompileError([f"wire {wid}: {src['label']} is {dh}'s own sender; wire from its PipeWire ports instead (the block {dst.get('block') or dst['node']} runs there)"])
                else:
                    i2 = from_sat_receiver(dh, src["sender"], dst, wid, src["label"], src["host"])
                    if i2 is None:
                        continue
                    impl += i2
            elif src["kind"] == "pw" and dst["kind"] == "nmos_rx":
                if dst["media"] != "audio":
                    raise CompileError([f"wire {wid}: an audio output cannot feed a video receiver"])
                if sh == dst["host"]:
                    raise CompileError([f"wire {wid}: {dst['label']} is {sh}'s own receiver (a source there); wire into its PipeWire ports instead"])
                sl, i1 = into_sender(sh, src, wid, None, whole=True)
                if not sl:
                    continue
                impl.append(i1)
                sid = sl.tx["id"]
                slabel = sl.tx.get("label") if sh == hub else (src.get("device") or src["node"])
                if rx_sources.get(dst["receiver"], sid) != sid:
                    raise CompileError([f"wire {wid}: receiver {dst['label']} already has another source"])
                rx_sources[dst["receiver"]] = sid
                d.patches[dst["receiver"]] = sid
                d.wire_patch[wid] = dst["receiver"]
                impl.append(f"IS-05 patch {dst['label']} ({dst['host']}) <- {slabel}")
            elif src["kind"] == "nmos_tx" and dst["kind"] == "nmos_rx":
                if dst["receiver"] in rx_sources and rx_sources[dst["receiver"]] != src["sender"]:
                    raise CompileError([f"wire {wid}: receiver {dst['label']} already has another source"])
                mt, mts = src.get("media_type"), dst.get("media_types")
                if mt and mts and mt not in mts and mt != "application/mp2t":
                    raise CompileError([f"wire {wid}: {dst['label']} cannot decode {mt} (accepts {', '.join(mts)})"])
                rx_sources[dst["receiver"]] = src["sender"]
                d.patches[dst["receiver"]] = src["sender"]
                d.wire_patch[wid] = dst["receiver"]
                impl.append(f"IS-05 patch {dst['label']} ({dst['host']}) <- {src['label']} ({src['host']})")
            else:
                raise CompileError([f"wire {wid}: cannot connect {src['kind']} to {dst['kind']}"])
        except CompileError as e:
            d.errors += e.errors
            continue
        d.wire_impl[wid] = impl
    # sources on the same channels of a sender mix (pick_slot warned per wire); a sender also wired by hand counts
    def mixed(links, where):
        feeds = {}
        for l in links:
            n_ = l["dst"]["node"]
            if n_ and n_.startswith("aes67-tx-"):
                src_id = (l["src"]["node"], bool(l["src"].get("monitor")), str(l["src"].get("ports")))
                feeds.setdefault(n_, []).append((src_id, None if l["dst"].get("ports") is None else set(l["dst"]["ports"])))
        for n_, fs in sorted(feeds.items()):
            if any(a != b_ and (pa is None or pb is None or pa & pb) for i, (a, pa) in enumerate(fs) for b_, pb in fs[i + 1:]):
                d.warnings.append(f"sources share channels of AES67 sender {n_}{where}: whoever receives them hears the sum")
    mixed(d.links, " on the hub")
    for host, sh_ in d.shares.items():
        mixed(sh_["links"], f" on {host}")
    # playout latency of the owl AES67 receivers the design uses: the wire's own setting, else the design's; a receiver
    # carrying several wires (channel slots, one stream) has one latency: the largest asked for
    owl_rx = set(hub_rx_pool) | {r["id"] for tr in transport.values() for r in tr.get("receivers") or []}
    for wid, rid in d.wire_patch.items():
        if rid not in owl_rx:
            continue
        v = wire_latency.get(wid) if wire_latency.get(wid) is not None else design_latency
        if v is None:
            continue
        if rid in d.rx_latency and d.rx_latency[rid] != v:
            d.warnings.append(f"wire {wid}: its receiver also carries a wire with latency {d.rx_latency[rid]:g} ms; one "
                              f"stream has one latency, so it gets {max(v, d.rx_latency[rid]):g} ms")
        d.rx_latency[rid] = max(v, d.rx_latency.get(rid, 0))
    for wid, rid in d.wire_patch.items():
        if rid in d.rx_latency and wid in d.wire_impl:
            d.wire_impl[wid].append(f"receiver playout latency {d.rx_latency[rid]:g} ms")
    for v in d.voices.values():
        if not v["mic"]:
            d.warnings.append(f"the voice assistant ({v['label']}) has nothing wired into 'listen': it cannot hear anything")
        if not v["reply"]:
            d.warnings.append(f"the voice assistant ({v['label']}) has no 'reply' wire: its answers play on the default speaker without ducking")
    if d.errors:
        raise CompileError(d.errors)
    d.wire_ends = wire_ends(design, inv, types, hub)
    return d


def _device_label(bid, inv, names):
    """A device block's name as the designer's canvas shows it (designer.js): the design's own name for it, else the
    system's without " Pro" / " Analog Stereo", with (input) / (output) when two on one machine would read the same."""
    own = (names.get(bid) or {}).get("label")
    if own:
        return own
    blk = inv.block(bid) if hasattr(inv, "block") else None
    if not blk:                                     # gone from the inventory (unplugged, satellite down)
        return "AES67 stream" if bid.startswith("sap:") else bid.split(":")[-1]

    def base(b):
        s = b.get("label") or ""
        for suffix in (" Pro", " Analog Stereo"):
            s = s[:-len(suffix)] if s.endswith(suffix) else s
        return s
    label = base(blk) or blk.get("label") or bid
    if blk.get("source") == "pipewire":
        twins = [b for b in getattr(inv, "blocks", None) or [] if b.get("source") == "pipewire"
                 and b.get("host") == blk.get("host") and base(b) == label]
        if len(twins) > 1:
            label += {"source": " (input)", "sink": " (output)"}.get(blk.get("class"), "")
    return label


def wire_ends(design, inv, types, hub=None):
    """wire id -> {id, from: end, to: end, text: "<from> → <to>", detail: the same with ports}, end = {block, port, label,
    port_label, host}: a wire's two ends in the names the canvas shows, for pages that say what a patch is for (the
    Network page). detail names a port only where its block has several on that side ("Bedroom AEC · mic (voice to
    keep)"). A wire whose block or device is gone keeps its ids as names. Pure; never raises on a malformed wire."""
    hub = hub or getattr(getattr(inv, "cfg", None), "name", None)
    names = design.get("devices") or {}
    procs = {b.get("id"): b for b in design.get("blocks") or [] if isinstance(b, dict) and b.get("id")}

    def end(ref, role):
        bid, pid = parse_ep(ref)
        if bid is None:
            return {"block": None, "port": None, "label": str(ref), "port_label": None, "host": None}
        side = "outputs" if role == "from" else "inputs"
        if bid in procs:
            b = procs[bid]
            bt = types.get(b.get("type"))
            ports = []
            if bt:
                try:
                    ports = bt.ports(bt.coerce(b.get("params")))[side]
                except Exception:
                    ports = []
            pl = next((p["label"] for p in ports if p["id"] == pid), pid)
            return {"block": bid, "port": pid, "label": b.get("label") or (bt.label if bt else bid), "port_label": pl,
                    "ports": len(ports), "host": b.get("host") or hub}
        blk, port = inv.port(bid, pid) if hasattr(inv, "port") else (None, None)
        host = (blk or {}).get("host")
        if not host and bid.startswith(("pw:", "nmos:")):
            host = bid.split(":")[1]                # pw:<host>:<node>, nmos:<host>
        return {"block": bid, "port": pid, "label": _device_label(bid, inv, names), "port_label": (port or {}).get("label") or pid,
                "ports": len((blk or {}).get(side) or []), "host": host}

    def named(e):
        """The end's label, with its port only where the block has several on that side (an AEC's mic and reference)."""
        return e["label"] + (f" · {e['port_label']}" if e.pop("ports", 0) > 1 and e["port_label"] else "")

    out = {}
    for w in design.get("wires") or []:
        if not isinstance(w, dict):
            continue
        wid = w.get("id") or f"{w.get('from')}->{w.get('to')}"
        a, b = end(w.get("from"), "from"), end(w.get("to"), "to")
        out[wid] = {"id": wid, "from": a, "to": b, "text": f"{a['label']} → {b['label']}", "detail": f"{named(a)} → {named(b)}"}
    return out


def receiver_wires(desired):
    """receiver id -> [wire ids]: the receivers a compiled design patches (IS-05, to an NMOS sender or with our own SDP)
    and the wires each one carries, in the design's order. Several wires share one receiver when their sources ride one
    sender (channel slots): unpatching it breaks all of them."""
    out = {}
    for wid, rid in (getattr(desired, "wire_patch", None) or {}).items():
        out.setdefault(rid, []).append(wid)
    for rid, rp in (getattr(desired, "raw_patches", None) or {}).items():
        if rp.get("wire") and rp["wire"] not in out.get(rid, []):
            out.setdefault(rid, []).append(rp["wire"])
    return out
