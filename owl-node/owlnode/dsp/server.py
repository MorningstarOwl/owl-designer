"""The `dsp` role's HTTP API (the controller proxies /api/dsp/* to it and serves the designer page).

  GET  /api/dsp/inventory   device blocks (hub PipeWire + every NMOS node) with live status
  GET  /api/dsp/palette     block types from dsp/blocks/*.yaml
  A design in an answer has a stand-in for each camera link (hidden.py), and a stand-in in a request becomes the link again.
  GET  /api/dsp/design      the deployed design (or, when none, a baseline built from the running patches)
  GET  /api/dsp/draft       PUT /api/dsp/draft   the canvas's work in progress (shared between browsers; a design that
                            repeats a wire id is refused, like plan and deploy do)
  POST /api/dsp/plan        {design} -> validation + diff against what runs (nothing changes)
  POST /api/dsp/deploy      {design, keep_prev?, allow_missing?} -> apply with verification; a failure rolls back to the
                            previous design. allow_missing: absent devices (an app stream that only exists while it
                            plays) leave their wires pending instead of failing; the reconcile wires them when they appear
  POST /api/dsp/rollback    re-apply the previous design
  POST /api/dsp/clear       tear down everything the deployer owns
  POST /api/dsp/control     {block, param, value}: live control (filter-chain) or a restart of that block (D1 form)
  GET  /api/dsp/status      wires ok/pending/missing, processes, patches, meters, events, mqtt, websocket clients, pictures (which TV shows what)
  POST /api/dsp/picture     {screen, source}: what a Screen block shows when nothing is cast to it (block ids; source null = nothing);
                            adds the wire when it is missing (pictures.py)
                            {screen, cast}: the Nyx cast block whose phones may put their screen there (null = none)
D2, named controls:
  GET  /api/dsp/controls            every control (key, name, type, range, value), meters with values, presets, panels
  GET  /api/dsp/controls/<ref>      one control by key, name or alias (meters include their level)
  POST /api/dsp/controls/set        {key|name, value, fade_s?}   PUT /api/dsp/controls/<ref> {value, fade_s?}
  GET  /api/dsp/ws                  WebSocket: hello + every change + meters at 4 Hz; set/recall/get messages (ws.py)
  GET  /api/dsp/probe?block=&port=  WebSocket: live PCM of that point of the hub's graph for the designer's probe (probe.py)
  GET/PUT /api/dsp/panels           the deployed design's panels (pages of controls); PUT changes no audio
  GET  /api/dsp/presets             POST /api/dsp/presets {name, keys|values, fade_s, id?}   DELETE /api/dsp/presets/<id>
  POST /api/dsp/presets/recall      {preset, fade_s?}
  GET  /api/dsp/tv/<host>     the TV on that node's HDMI, and the TVs and inputs Home Assistant has: what "Which TV is this?" asks with
  POST /api/dsp/tv            {host, label, tv, tv_input, sound}: a Screen block for it, in the running design (pictures.py with_screen)
  POST /api/dsp/join                 a one-time pass and the line to paste on a new machine; GET: how each one is doing;
                                    /api/dsp/join/<pass>/... is for that machine (join.py)
  GET  /api/dsp/mqtt                the HA bridge's state (broker, entities, errors; never the password)
  GET  /api/dsp/previews            which MediaMTX preview paths are live (for the HA add-on's designer)
  GET  /api/dsp/sap                 AES67 streams announced over SAP (Dante, ...), with their SDPs (OWL_SAP=off: none)
  POST /api/dsp/inject              {block, port, kind, level_db, freq_hz, duration_s}: a test signal into an input
                                    (inject.py; on a satellite's port, that satellite plays it); POST .../<id> {level_db};
                                    DELETE .../<id>; GET /api/dsp/inject: what plays now
  GET  /api/dsp/sounds              the sound library (sounds.py); POST /api/dsp/sounds?name=<file> {the file} adds one;
                                    GET .../<name>/file; DELETE .../<name>. A Sound player block plays one on <block>.play
  GET  /api/dsp/health              what needs attention (PTP, packet loss, restarts, nodes; health.py)
  GET  /metrics                     Prometheus metrics of the whole system (health.py)
  GET  /api/dsp/history             the last deployed designs; GET /api/dsp/history/<id> one of them
  GET  /api/dsp/backup              this hub's backup bundle (backup.py), without camera links; the satellites keep the whole one
  POST /api/dsp/restore             {code, backup, keep_names?}: restore a bundle on this hub, with its pairing code (re-pairs the nodes, re-applies the
                                    design; keep_names: the old hub stays on as a node, its names are kept)
D3, satellites (a node without the hub role runs this server in satellite mode: the PipeWire executor of its share,
see satellite.py; the hub's dsp finds it on :8362 through the registry):
  GET  /api/dsp/graph               this host's PipeWire graph for the hub's inventory
  GET  /api/dsp/share               PUT /api/dsp/share {share}      POST /api/dsp/control {set, params}   POST /api/dsp/clear
  GET  /api/dsp/status              {mode: satellite, share, procs, wires, taps, events, auth, key_id}
  GET  /api/dsp/hub-backup          PUT /api/dsp/hub-backup {bundle}: the latest backup of the hub (for a replacement hub)
  PUT  /api/dsp/pair                {registry, hub, hub_name, key, code?}   DELETE /api/dsp/pair
  0.14: everything here but healthz, status, graph, palette and the injector list needs the house key (auth.py); pairing
  needs the node's pairing code (or the key it holds); the hub backup can also be fetched with the pairing code
  (X-Owl-Pairing-Code), for `install.sh --hub --restore-from <node>`.
Every request on both sides passes websec.Guard first (Host allow-list, same-origin writes and WebSockets).
"""
import json, os, re, signal, sys, threading, time, urllib.error
from urllib.parse import parse_qs
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import unquote, urlsplit

from .. import VERSION, build_id, config, websec
from ..config import atomic_write, read_json
from ..controller import Controller
from . import auth
from . import blocks as B
from .compiler import duplicate_wire_ids
from .controls import Controls
from .deploy import DESIGN, DRAFT, DeployError, Deployer
from .hidden import Links
from .inventory import Inventory
from .meters import Taps
from .mqtt import Bridge
from .satellite import ShareDeployer, graph_objects
from .tv import Screens
from .voice import VoiceSet
from .ws import Session
from .clients import Clients
from .phone import Phone, PhoneError
from .rooms import rooms_of
from .ha import Areas, HaError, Home
from .nodes import KEYS, NodeBook, NodeError, same_address
from . import probe as P
from . import sap as SAP
from . import backup as BK
from . import health as HL
from . import inject as INJ
from . import hdmi as HDMI
from . import join as JOIN
from . import pictures as PIC
from . import sounds as SND
from .satellite import NOT_PAIRED, http_error
from .satellite import http as sat_http


def log(*a):
    print(time.strftime("%H:%M:%S"), "dsp:", *a, flush=True)


UNAUTHORIZED = ("this node takes that only from the hub it is paired with (house key): add it in the hub's designer "
                "with its pairing code")


WEB_PORT = int(os.environ.get("OWL_CONTROLLER_PORT", "8361"))      # where the designer is served (controller.py)


RUN = os.urandom(8).hex()               # this start of the program: one machine at two addresses shows the same, a copy of its card another


class SatHandler(websec.Guard, BaseHTTPRequestHandler):
    """Satellite mode: the executor's API (no designer, no controls, no MQTT). See the module docstring for what needs
    the house key."""
    sd = None
    tv = None                     # what is on this machine's HDMI (hdmi.py)
    injector = INJ.Injector(log=lambda *a: log(*a))
    server_version = "owl-node-dsp/" + VERSION
    protocol_version = "HTTP/1.1"

    def log_message(self, fmt, *args):
        pass

    def _send(self, code, body):
        data = json.dumps(body).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(data)

    def _body(self):
        return websec.read_json(self)

    def _authorized(self):
        if auth.authorized(self):
            return True
        log(f"refused {self.command} {urlsplit(self.path).path} from {self.client_address[0]}: not the paired hub")
        return False

    def do_GET(self):
        p = urlsplit(self.path).path
        try:
            if p == "/healthz":
                return self._send(200, {"ok": True, "version": VERSION, "build": build_id(), "mode": "satellite"})
            if p == "/api/dsp/status":
                return self._send(200, dict(self.sd.status(), **self._identity(), **self._move_proof()))
            if p == "/api/dsp/graph":
                return self._send(200, {"host": self.sd.cfg.name, "time": time.time(), "objects": graph_objects()})
            if p == "/api/dsp/palette":
                return self._send(200, {"types": sorted(B.load())})
            if p == "/api/dsp/inject":
                return self._send(200, {"injections": self.injector.active()})
            if p == "/api/dsp/share":
                if not self._authorized():
                    return self._send(401, {"ok": False, "error": UNAUTHORIZED})
                return self._send(200, {"share": self.sd.share, "applied_at": self.sd.applied_at, "error": self.sd.error})
            if p == "/api/dsp/hub-backup":
                # the hub, or whoever stands at this node with its pairing code (install.sh --hub --restore-from <node>)
                code = self.headers.get("X-Owl-Pairing-Code")
                if not (code and auth.code_ok(code)) and not self._authorized():
                    return self._send(401, {"ok": False, "error": "give this node's pairing code (X-Owl-Pairing-Code): "
                                                                  "install.sh --pairing-code shows it there"})
                b = BK.stored()
                return self._send(200, b) if b else self._send(404, {"error": "no hub backup stored here yet"})
        except Exception as e:
            return self._send(500, {"error": f"{type(e).__name__}: {e}"})
        self._send(404, {"error": "not found (satellite dsp role)"})

    def _identity(self):
        """Who this node is, which hub it is paired with (E1: a hub adds nodes by address) and with which key (its
        fingerprint: the hub sees whether this node holds its key, never the key)."""
        c = self.sd.cfg
        rec = auth.pairing()
        return {"label": getattr(c, "label", None) or c.name, "area": getattr(c, "area", None), "roles": list(c.roles),
                "paired": auth.public_pairing(rec), "auth": auth.state(rec), "key_id": auth.key_id((rec or {}).get("key")),
                "run": RUN, "registries": list(c.registries), "tv": self.tv.look() if self.tv else None}

    def _move_proof(self):
        """?challenge=<nonce>: the hub asks whether the node the registry shows at a new address is the one it paired
        (auth.py: a node that moved). The proof covers the address this request reached, so it cannot be relayed."""
        nonce = (parse_qs(urlsplit(self.path).query).get("challenge") or [None])[0]
        if not nonce:
            return {}
        proof = auth.node_move_proof(nonce, self.connection.getsockname()[0])
        return {"challenge": nonce, "proof": proof} if proof else {}

    def do_DELETE(self):
        p = urlsplit(self.path).path
        code = self.headers.get("X-Owl-Pairing-Code")
        if p == "/api/dsp/pair" and code and auth.code_ok(code):
            pass                                    # unpairing at the node itself, with its code
        elif p.startswith(("/api/dsp/inject/", "/api/dsp/pair")) and not self._authorized():
            return self._send(401, {"ok": False, "error": UNAUTHORIZED})
        if p.startswith("/api/dsp/inject/"):
            try:
                return self._send(200, self.injector.stop(p[len("/api/dsp/inject/"):]))
            except INJ.InjectError as e:
                return self._send(404, {"error": str(e)})
        if p == "/api/dsp/pair":
            try:
                os.unlink(config.HUB_FILE)
            except FileNotFoundError:
                pass
            log("unpaired: back to node.yaml's registry / mDNS")
            return self._send(200, {"ok": True, "host": self.sd.cfg.name})
        self._send(404, {"error": "not found"})

    def _pair(self, b):
        reg = str(b.get("registry") or "").rstrip("/")
        if not reg.startswith(("http://", "https://")):
            raise ValueError("registry must be the hub's registry URL (http://<hub>:8010)")
        key = b.get("key")
        if not isinstance(key, str) or not auth.KEY_RE.match(key):
            raise ValueError("the hub sent no house key: update the hub to owl-node 0.14 or later first")
        why = auth.may_pair(self, b)
        if why:
            log(f"refused a pairing from {self.client_address[0]}: {why}")
            return self._send(401 if "code" in why else 403, {"ok": False, "error": why})
        rec = {"registry": reg, "hub": b.get("hub"), "hub_name": b.get("hub_name"), "paired_at": time.time(), "key": key}
        atomic_write(config.HUB_FILE, rec)
        log(f"paired with hub {rec['hub_name'] or rec['hub']} (registry {reg}, key {auth.key_id(key)}, from {self.client_address[0]})")
        return self._send(200, dict({"ok": True, "host": self.sd.cfg.name, "version": VERSION}, **self._identity()))

    def do_PUT(self):
        p = urlsplit(self.path).path
        try:
            b = self._body()
            if p == "/api/dsp/pair":
                return self._pair(b)
            if p in ("/api/dsp/share", "/api/dsp/hub-backup") and not self._authorized():
                return self._send(401, {"ok": False, "error": UNAUTHORIZED})
            if p == "/api/dsp/share":
                return self._send(200, self.sd.apply(b.get("share") if "share" in b else b))
            if p == "/api/dsp/hub-backup":
                return self._send(200, BK.store(b))
        except websec.BodyError as e:
            return self._send(e.code, {"ok": False, "error": str(e)})
        except (KeyError, ValueError, TypeError) as e:
            return self._send(400, {"ok": False, "error": f"bad request: {e}"})
        except Exception as e:
            return self._send(409, {"ok": False, "error": f"{type(e).__name__}: {e}"})
        self._send(404, {"error": "not found"})

    def do_POST(self):
        p = urlsplit(self.path).path
        try:
            b = self._body()
            if (p in ("/api/dsp/control", "/api/dsp/inject", "/api/dsp/clear") or p.startswith("/api/dsp/inject/")) \
                    and not self._authorized():
                return self._send(401, {"ok": False, "error": UNAUTHORIZED})
            if p == "/api/dsp/control":
                return self._send(200, self.sd.control(b.get("set") or [], b.get("params") or {}, b.get("procs") or {}, b.get("popup") or []))
            if p == "/api/dsp/inject":                  # the hub resolved the canvas port to this node's PipeWire node
                return self._send(200, self.injector.start(b["node"], b.get("ports"), b.get("label"), b.get("kind") or "white",
                                                           b.get("level_db", INJ.DEFAULT_DB), b.get("freq_hz") or 1000, b.get("duration_s") or 30))
            if p.startswith("/api/dsp/inject/"):
                return self._send(200, self.injector.set_level(p[len("/api/dsp/inject/"):], b["level_db"]))
            if p == "/api/dsp/clear":
                return self._send(200, self.sd.clear())
        except websec.BodyError as e:
            return self._send(e.code, {"ok": False, "error": str(e)})
        except INJ.InjectError as e:
            return self._send(400, {"ok": False, "error": str(e)})
        except (KeyError, ValueError, TypeError) as e:
            return self._send(400, {"ok": False, "error": f"bad request: {e}"})
        except Exception as e:
            return self._send(409, {"ok": False, "error": f"{type(e).__name__}: {e}"})
        self._send(404, {"error": "not found"})


class Handler(websec.Guard, BaseHTTPRequestHandler):
    book = None
    registry = None
    dep = None
    inv = None
    types = None
    ctl = None
    mqtt = None
    sap = None
    links = None                  # hidden.Links
    clients = None                # clients.Clients: the programs that belong to a block but run elsewhere (the face)
    joins = JOIN.Joins()          # the passes of machines that are joining (hub)
    areas = None                  # ha.Areas: Home Assistant's rooms, for the designer's Room picker
    injector = INJ.Injector(log=lambda *a: log(*a))
    sounds = None                 # sounds.Library (hub)
    player = None                 # sounds.Player (hub)
    inject_remote = {}            # hub id "<host>:<id>" -> (host, the satellite's id)
    ws_clients = 0
    server_version = "owl-node-dsp/" + VERSION
    protocol_version = "HTTP/1.1"

    def log_message(self, fmt, *args):
        pass

    def _send(self, code, body):
        data = json.dumps(body).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(data)

    def _body(self):
        return websec.read_json(self)

    def do_GET(self):
        p = urlsplit(self.path).path
        try:
            if p == "/healthz":
                return self._send(200, {"ok": True, "version": VERSION, "build": build_id()})
            if p == "/api/dsp/ws":
                return self._ws()
            if p == "/api/dsp/probe":
                if not P.ProbeSession(self, self.dep, log).run():
                    return self._send(400, {"error": "expected a WebSocket upgrade"})
                return
            if p == "/api/dsp/inventory":
                return self._send(200, self.inv.refresh().public())
            if p == "/api/dsp/palette":
                return self._send(200, {"types": [t.palette() for t in self.types.values()]})
            if p == "/api/dsp/design":
                if self.dep.design:
                    return self._send(200, {"deployed": True, "design": self._links().hide(self.dep.design)})
                return self._send(200, {"deployed": False, "design": self.dep.baseline_design()})
            if p == "/api/dsp/draft":
                return self._send(200, {"draft": self._links().hide(self.dep.draft())})
            if p == "/api/dsp/status":
                st = self.dep.status()
                st["mqtt"] = self.mqtt.status() if self.mqtt else {"enabled": False}
                st["voice"] = self.ctl.voice.status() if self.ctl.voice else None
                st["voices"] = [v.status() for v in self.ctl.satellites()]     # 0.14: one per room's assistant
                st["probes"] = P.active()
                st["sap"] = self.sap.status() if self.sap else {"enabled": False}
                st["backup"] = {"pushed": BACKUP_PUSHED}
                st["ws_clients"] = Handler.ws_clients
                st["controls_version"] = self.ctl.version
                st["clients"] = self.clients.status() if self.clients else []
                st["pictures"] = PIC.table(self.dep.design or {}, self.types, self.dep.cfg.name, self.ctl.screens.last if self.ctl.screens else lambda bid: None, self.ctl.meter_values())
                return self._send(200, st)
            if p == "/api/dsp/clients":
                return self._send(200, {"clients": self.clients.status() if self.clients else []})
            if p.startswith("/api/dsp/phone/"):
                return self._phone_health(unquote(p[len("/api/dsp/phone/"):]))
            if p == "/api/dsp/rooms":
                lst = self.ctl.listing()
                voices = lst.get("voices") or ([lst["voice"]] if lst.get("voice") else [])
                hub = getattr(self.dep.cfg, "ha_name", None) or self.dep.cfg.name
                return self._send(200, {"hub": hub, "rooms": rooms_of(voices)})
            if p == "/api/dsp/ha/areas":
                return self._ha_areas(unquote(self.path).endswith("?fresh=1") or "fresh=1" in self.path)
            if p == "/api/dsp/controls":
                return self._send(200, self.ctl.listing())
            if p.startswith("/api/dsp/controls/"):
                try:
                    return self._send(200, self.ctl.get(unquote(p[len("/api/dsp/controls/"):])))
                except DeployError as e:
                    return self._send(404, {"error": str(e)})
            if p == "/api/dsp/panels":
                return self._send(200, {"panels": (self.dep.design or {}).get("panels") or [], "deployed": bool(self.dep.design)})
            if p == "/api/dsp/presets":
                return self._send(200, {"presets": (self.dep.design or {}).get("presets") or [], "last": self.ctl.last_preset})
            if p == "/api/dsp/mqtt":
                return self._send(200, self.mqtt.status() if self.mqtt else {"enabled": False})
            if p == "/api/dsp/nodes":
                return self._send(200, self._nodes())
            if p.startswith("/api/dsp/tv/"):
                return self._tv(unquote(p[len("/api/dsp/tv/"):]))
            if p == "/api/dsp/join":
                return self._send(200, {"joins": self.joins.listing()})
            if p.startswith("/api/dsp/join/"):
                return self._join_get(*p[len("/api/dsp/join/"):].partition("/")[::2])
            if p == "/api/dsp/history":
                return self._send(200, {"history": self.dep.history()})
            if p.startswith("/api/dsp/history/"):
                try:
                    h = self.dep.history_item(unquote(p[len("/api/dsp/history/"):]))
                    return self._send(200, dict(h, design=self._links().hide(h["design"])))
                except DeployError as e:
                    return self._send(404, {"error": str(e)})
            if p == "/api/dsp/inject":
                return self._send(200, {"injections": self._injections()})
            if p == "/api/dsp/sounds":
                return self._send(200, {"sounds": self.sounds.list(), "playing": self.player.status(), "quiet_since": self.player.quiet_since(),
                                        "limits": {"file_mb": SND.MAX_FILE // 2**20, "total_mb": SND.MAX_TOTAL // 2**20}})
            if p.startswith("/api/dsp/sounds/") and p.endswith("/file"):
                return self._sound_file(unquote(p[len("/api/dsp/sounds/"):-len("/file")]))
            if p == "/api/dsp/health":
                return self._send(200, self.ctl.health.check() if self.ctl.health else {"ok": True, "issues": []})
            if p == "/metrics":
                data = HL.metrics(self.dep, self.inv, self.dep.taps, self.ctl.health, VERSION).encode()
                self.send_response(200)
                self.send_header("Content-Type", "text/plain; version=0.0.4; charset=utf-8")
                self.send_header("Content-Length", str(len(data)))
                self.end_headers()
                return self.wfile.write(data)
            if p == "/api/dsp/backup":
                return self._send(200, self._links().backup(BK.make(self.dep.cfg.name), self._links().hide))
            if p == "/api/dsp/sap":
                if not self.sap:
                    return self._send(200, {"enabled": False, "streams": []})
                return self._send(200, dict(self.sap.status(), enabled=True, streams=self.sap.dir.list()))
            if p == "/api/dsp/previews":
                # MediaMTX's API is on the hub's loopback: the remote designer (HA add-on) reads preview state here
                return self._send(200, {"previews": self.dep.ctl.previews()})
            if p == "/api/dsp/voice":
                blk = (parse_qs(urlsplit(self.path).query).get("block") or [None])[0]   # ?block=<id>: that room's
                v = self.ctl.voices.by_block(blk) if (blk and self.ctl.voices) else self.ctl.voice
                if blk and v is None:
                    return self._send(404, {"error": f"no voice assistant for block {blk!r}"})
                return self._send(200, v.status() if v else {"enabled": False})
        except Exception as e:
            return self._send(500, {"error": f"{type(e).__name__}: {e}"})
        self._send(404, {"error": "not found"})

    def _links(self):
        """What hides the camera links of a design on its way out, and puts them back on its way in."""
        if Handler.links is None or Handler.links.types is not self.types:
            Handler.links = Links(self.types or {}, lambda: Handler.dep.saved_designs())
        return Handler.links

    def _ws(self):
        Handler.ws_clients += 1
        try:
            s = Session(self, self.ctl, log)
            if not s.run():
                self._send(400, {"error": "expected a WebSocket upgrade"})
        finally:
            Handler.ws_clients -= 1

    def do_PUT(self):
        p = urlsplit(self.path).path
        try:
            b = self._body()
            if p == "/api/dsp/draft":
                draft = b.get("draft") if "draft" in b else b
                dup = duplicate_wire_ids(draft) if isinstance(draft, dict) else []
                if dup:
                    return self._send(400, {"ok": False, "error": "; ".join(dup), "errors": dup})
                atomic_write(DRAFT, self._links().reveal(draft))
                return self._send(200, {"ok": True, "hidden": self._links().typed(draft)})
            if p == "/api/dsp/panels":
                return self._send(200, self.ctl.set_panels(b.get("panels") if "panels" in b else b))
            if p.startswith("/api/dsp/controls/"):
                return self._send(200, self.ctl.set(unquote(p[len("/api/dsp/controls/"):]), b.get("value"), fade_s=float(b.get("fade_s") or 0),
                                                    source=b.get("source") or "api"))
        except websec.BodyError as e:
            return self._send(e.code, {"ok": False, "error": str(e)})
        except DeployError as e:
            return self._send(409, {"ok": False, "error": str(e)})
        except (KeyError, ValueError, TypeError) as e:
            return self._send(400, {"error": f"bad request: {e}"})
        except Exception as e:
            return self._send(500, {"error": f"{type(e).__name__}: {e}"})
        self._send(404, {"error": "not found"})

    def _registry_url(self):
        """The hub's registry as a node on the LAN reaches it (a loopback URL is rewritten to the address the browser
        used for this hub)."""
        reg = (Handler.registry or "").rstrip("/")
        u = urlsplit(reg)
        if u.hostname in ("127.0.0.1", "localhost", "::1", None):
            host = self._public_host().rsplit(":", 1)[0] or self.dep.cfg.ip
            reg = f"http://{host}:{u.port or 8010}"
        return reg

    def _public_host(self):
        """host[:port] the browser used for the designer (the controller forwards it; a direct call has Host)."""
        return self.headers.get("X-Forwarded-Host") or self.headers.get("Host") or ""

    def _hub_url(self):
        h = self._public_host()
        if not h or h.startswith(("127.", "localhost")):
            h = f"{self.dep.cfg.ip}:{WEB_PORT}"
        return f"http://{h}"

    def _nodes(self):
        """Every node the designer knows: added by address and/or found in the registry, with what the hub sees."""
        inv = self.inv
        added = {e["host"]: e for e in self.book.entries()}
        nst = (inv.nmos or {}).get("status") or {}
        registered = {(nst.get(n["id"]) or {}).get("name") for n in (inv.nmos or {}).get("nodes") or []}
        design_hosts, screens = {}, {}
        for b in (self.dep.design or {}).get("blocks") or []:
            if b.get("host"):
                design_hosts[b["host"]] = design_hosts.get(b["host"], 0) + 1
                if b.get("type") == "screen":
                    screens[b["host"]] = b["id"]
        out = []
        for host in sorted(set(added) | set(inv._probes)):
            mine = auth.key_id(auth.node_key((added.get(host) or {}).get("salt")))
            c = inv._probes.get(host)
            st = (c.status if c else None) or {}
            pw_n = sum(1 for b in inv.blocks if b.get("host") == host and b.get("source") == "pipewire")
            out.append({"host": host, "label": st.get("label") or (added.get(host) or {}).get("label") or host,
                        "url": (c.url if c else (added.get(host) or {}).get("url")), "added": host in added, "from_registry": host in registered,
                        "ok": bool(c and c.ok), "seen": bool(c and c.seen), "error": c.error if c else None,
                        # 0.14: auth = unpaired | legacy (paired before 0.14, the key is on its way) | key; key_ok: it
                        # holds this hub's key (False: a hub reinstalled without its backup: pair it again with its code)
                        # (legacy from one that has proved a key before: not the same pairing any more, it needs its code)
                        "auth": "unpaired" if st.get("auth") == "legacy" and (added.get(host) or {}).get("trust") else st.get("auth"), "key_ok": (st.get("key_id") == mine) if st.get("auth") == "key" else None,
                        "version": c.version if c else None, "build": c.build if c else None, "paired": st.get("paired"), "area": st.get("area"),
                        "devices": pw_n, "design_blocks": design_hosts.get(host, 0),
                        "tv": HDMI.reported(st) if c and c.ok else None, "screen": screens.get(host),
                        "transport": {k: len(v) for k, v in (inv.node_transport.get(host) or {}).items()}})
        return {"hub": self.dep.cfg.name, "registry": self._registry_url(), "nodes": out, "removed": sorted(self.book.removed)}

    # ---- a machine that joins by itself (join.py)
    def _raw(self, code, data, ctype):
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(data)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(data)

    def _join_get(self, pw, what):
        try:
            self.joins.check(pw)
            if what == "script":
                return self._raw(200, JOIN.script(f"http://{self.dep.cfg.ip}:{WEB_PORT}", pw).encode(), "text/x-shellscript; charset=utf-8")
            if what == "kit":
                return self._raw(200, JOIN.kit(), "application/gzip")
        except JOIN.JoinError as e:
            return self._raw(200, JOIN.refusal(str(e)).encode(), "text/x-shellscript; charset=utf-8") if what == "script" \
                else self._send(410, {"ok": False, "error": str(e)})
        return self._send(404, {"error": "not found"})

    def _join_post(self, pw, what, b):
        text = lambda k, n: re.sub(r"[\x00-\x1f\x7f]", " ", str(b.get(k) or ""))[:n].strip()      # noqa: E731
        try:
            if what == "hello":
                there = {}
                for e in self.book.entries():
                    at = text("address", 60)
                    there[e["host"]] = (at if same_address(e["url"], f"http://{at}") else urlsplit(e["url"]).hostname, self._answers(e["host"]))
                name = JOIN.free_name(text("name", 60), text("address", 60), self.dep.cfg.name, there)
                e = self.joins.note(pw, state="installing", name=name, step="starting", error=None)
                log(f"join: {text('name', 60)} at {text('address', 60)} runs the line of {e['id']}" + (f", as {name}" if name != text("name", 60) else ""))
                return self._send(200, {"ok": True, "name": name})
            if what == "step":
                self.joins.note(pw, state="installing", step=text("step", 120), error=None)
                return self._send(200, {"ok": True})
            if what == "failed":
                e = self.joins.note(pw, state="failed", error=text("error", 300))
                log(f"join: {e['name'] or e['id']} gave up: {e['error']}")
                return self._send(200, {"ok": True})
            if what == "done":
                me = {self.dep.cfg.ip, "127.0.0.1", "localhost", self.dep.cfg.name}
                r = self.joins.join(pw, lambda: self.book.add(text("address", 60), self.dep.cfg.name, self._lan_registry(),
                                                              f"http://{self.dep.cfg.ip}:{WEB_PORT}", me, code=text("code", 20) or "-", alive=self._answers))
                self.joins.tv(pw, text("tv", 200))
                self.inv.time = 0
                log(f"join: {r['host']} joined ({r['url']}, owl-node {r.get('version')})")
                return self._send(200, {"ok": True, "host": r["host"], "label": r["label"]})
        except JOIN.JoinError as e:
            return self._send(410, {"ok": False, "error": str(e)})
        except NodeError as e:
            return self._send(400, {"ok": False, "error": str(e)})
        return self._send(404, {"error": "not found"})

    # ---- the TV of a node (hdmi.py)
    def _tv(self, host):
        """What the designer needs to ask which TV this is; with everything already chosen that can be known."""
        n = next((n for n in self._nodes()["nodes"] if n["host"] == host and n["added"]), None)
        if n is None:
            return self._send(404, {"ok": False, "error": f"no machine {host!r} on this hub"})
        t = n["tv"] or {}
        why = (f"{n['label']} does not answer yet" if not n["ok"] else
               f"the TV on {n['label']} is in the design already" if n["screen"] else
               f"{n['label']} runs an owl-node that does not say what is on its HDMI: update it first" if n["tv"] is None else
               f"the programs that show pictures are not set up on {n['label']} (owl-node/screen/install.sh there)" if not t["programs"] else None)
        out = {"ok": True, "host": host, "label": n["label"], "area": n["area"], "screen": n["screen"], "why": why,
               "connected": t.get("connected"), "programs": t.get("programs"), "tvs": [], "suggested": None, "ha_error": None,
               "sounds": PIC.sounds(self.inv.blocks, host)}
        used = {}
        for b in (self.dep.design or {}).get("blocks") or []:
            if b.get("type") == "screen" and (b.get("params") or {}).get("tv"):
                used[b["params"]["tv"]] = b.get("label") or "Screen"
        try:
            port = (out["connected"] or {}).get("input")
            for v in Home().tvs():
                out["tvs"].append(dict(v, used_by=used.get(v["entity"]), input=HDMI.match_input(v["inputs"], port)))
            out["suggested"] = HDMI.suggest(out["tvs"], (out["connected"] or {}).get("name"))
        except HaError as e:
            out["ha_error"] = str(e)
        return self._send(200, out)

    def _tv_add(self, b):
        b = b if isinstance(b, dict) else {}
        host, text = b.get("host"), {k: re.sub(r"[\x00-\x1f\x7f]", " ", str(b.get(k) or ""))[:n].strip() for k, n in (("label", 40), ("tv", 120), ("tv_input", 60))}
        n = next((n for n in self._nodes()["nodes"] if n["host"] == host and n["added"]), None)
        if n is None or not n["ok"]:
            return self._send(409, {"ok": False, "error": f"{host} does not answer"})
        p = (n["tv"] or {}).get("programs")
        if not p:
            return self._send(409, {"ok": False, "error": f"the programs that show pictures are not set up on {n['label']}"})
        sound = b.get("sound") or None
        if sound and sound not in [s["id"] for s in PIC.sounds(self.inv.blocks, host)]:
            return self._send(409, {"ok": False, "error": "that sound output is not there any more"})
        params = {"tv": text["tv"], "tv_input": text["tv_input"] if text["tv"] else "", "sink": p["sink"], "phones": p["phones"], "jellyfin": p["jellyfin"]}
        try:
            r = self.dep.add_screen(host, text["label"] or f"{n['label']} TV", params, sound)
        except DeployError as e:
            return self._send(409, {"ok": False, "error": str(e)})
        log(f"tv: {text['label']!r} on {host}: {text['tv'] or 'not in Home Assistant'}, input {text['tv_input'] or '-'}, sound {sound or '-'}")
        return self._send(200, r)

    def _answers(self, host):
        """Does the machine the book knows by this name answer where the book says it is?"""
        c = self.inv._probes.get(host)
        return bool(c and getattr(c, "there", c.ok))

    def _lan_registry(self):
        """The registry for a machine that came in through the join line: a loopback address becomes this hub's own."""
        u = urlsplit((Handler.registry or "").rstrip("/"))
        return f"{u.scheme or 'http'}://{self.dep.cfg.ip}:{u.port or 8010}" if u.hostname in ("127.0.0.1", "localhost", "::1", None) else u.geturl()

    # ---- the sound library (sounds.py)
    def _sounds_changed(self, what):
        log(f"sounds: {what}")
        self.ctl.refresh(force=True)                     # a Sound player's select lists the library
        self.ctl.bus.publish({"type": "design", "name": (self.dep.design or {}).get("name"), "kind": "sounds",
                              "version": self.ctl.version})

    def _ha_areas(self, fresh=False):
        """GET /api/dsp/ha/areas: the rooms Home Assistant holds, so a Nyx's area is picked, not typed."""
        a = self.areas
        if a is None:
            return self._send(503, {"error": "no Home Assistant lookup in this role"})
        try:
            areas, cached = a.get(fresh=fresh)
        except HaError as e:
            return self._send(409, {"ok": False, "configured": a.configured(), "error": str(e)})
        return self._send(200, {"ok": True, "configured": True, "cached": cached, "areas": areas})

    def _phone(self, bid):
        """The phone block `bid` of the deployed design: (its params, None) or (None, (code, body))."""
        design = self.dep.design or {}
        blk = next((x for x in design.get("blocks") or [] if x.get("id") == bid), None)
        if not blk:
            return None, (404, {"error": f"no block {bid!r} in the deployed design"})
        bt = self.types.get(blk.get("type"))
        if not bt or bt.engine != "phone":
            return None, (400, {"error": f"block {bid!r} is a {blk.get('type')}, not a phone"})
        return bt.coerce(blk.get("params") or {}), None      # a design carries what was set; defaults come from the type

    def _phone_health(self, bid):
        """GET /api/dsp/phone/<block>: is the phone there? (its /health is open, so no token is needed to ask)."""
        params, err = self._phone(bid)
        if err:
            return self._send(*err)
        ph = Phone(params.get("address"), params.get("announce_token_file"), log=log)
        h = ph.health()
        return self._send(200, {"block": bid, "address": ph.address, "there": h is not None, "health": h})

    def _announce(self, b):
        """POST /api/dsp/announce {block, text}: make her say it, through the phone block's own address and token."""
        bid = str(b.get("block") or "").strip()
        text = str(b.get("text") or b.get("message") or "")
        if not bid:
            return self._send(400, {"error": "block: the phone block to announce through"})
        params, err = self._phone(bid)
        if err:
            return self._send(*err)
        ph = Phone(params.get("address"), params.get("announce_token_file"), log=log)
        try:
            out = ph.announce(text)
        except PhoneError as e:
            return self._send(409, {"ok": False, "block": bid, "error": str(e)})
        self.ctl.bus.publish({"type": "announce", "block": bid, "text": " ".join(text.split())[:300]})
        return self._send(200, {"ok": True, "block": bid, "phone": out})

    def _client(self, b):
        """A client saying it is here: register it, and answer with what the deployed design says it should be.

        This is the whole of N3: the face does not read an env file for which assistant it belongs to — it asks, and the
        design answers. A client whose block is gone is told so (404) rather than silently showing the wrong room."""
        bid = str(b.get("block") or "").strip()
        if not bid:
            return self._send(400, {"error": "block: the id of the block this client belongs to"})
        design = self.dep.design or {}
        blk = next((x for x in design.get("blocks") or [] if x.get("id") == bid), None)
        if not blk:
            return self._send(404, {"error": f"no block {bid!r} in the deployed design", "deployed": bool(design)})
        bt = self.types.get(blk.get("type"))
        if not bt or bt.engine != "client":
            return self._send(400, {"error": f"block {bid!r} is a {blk.get('type')}, not a client block"})
        params = bt.coerce(blk.get("params") or {})
        ref = str(params.get("nyx") or "").strip() or None
        self.clients.beat(bid, host=b.get("host"), app=b.get("app"))    # a real client block, asking: it is here
        # The hub's original satellite is bound to its block by port, not by id (Voice.block_id is None for it), so match
        # the way VoiceSet.by_block does: by id, or — for the original one — by the block its port belongs to.
        try:
            v = next((x for x in (self.ctl.satellites() or [])
                       if x.block_id == ref or (x.block_id is None and (x._block() or {}).get("block") == ref)), None)
            nyx = v.status() if v is not None else None
        except Exception as e:  # noqa: BLE001 - a screen asking must never get a blank 500
            log(f"client {bid}: {type(e).__name__}: {e}")
            return self._send(500, {"error": f"looking up {ref!r}: {type(e).__name__}: {e}"})
        if ref and nyx is None:
            return self._send(409, {"error": f"block {bid!r} follows {ref!r}, which is not running (deployed?)",
                                    "deployed": bool(design)})
        return self._send(200, {
            "ok": True, "block": bid, "label": blk.get("label"), "type": blk.get("type"), "deployed": bool(design),
            "nyx": ref,
            "satellite": (nyx or {}).get("satellite"),      # the VoiceFeed filter: None means the primary assistant
            "area": (nyx or {}).get("area"),
            "voice_port": (nyx or {}).get("port"),
            "params": params,
        })

    def _sound_upload(self):
        try:
            data = websec.read_body(self, SND.MAX_FILE)  # over the limit: the body is not read, the connection closes
        except websec.BodyError as e:
            msg = f"at most {SND.MAX_FILE // 2**20} MB per sound" if e.code == 413 else str(e)
            return self._send(e.code, {"ok": False, "error": msg})
        name = (parse_qs(urlsplit(self.path).query).get("name") or ["sound"])[0]
        try:
            r = self.sounds.add(name, data)
        except SND.SoundError as e:
            return self._send(400, {"ok": False, "error": str(e)})
        self._sounds_changed(f"added {r['name']} ({r['size']} bytes, {r['format']})")
        return self._send(200, dict(r, ok=True))

    def _sound_file(self, name):
        try:
            path = self.sounds.path(name)
            fmt = self.sounds.info(name)["format"]
        except SND.SoundError as e:
            return self._send(404, {"error": str(e)})
        with open(path, "rb") as f:
            data = f.read()
        self.send_response(200)
        self.send_header("Content-Type", {"wav": "audio/wav", "flac": "audio/flac", "ogg": "audio/ogg", "mp3": "audio/mpeg"}.get(fmt, "application/octet-stream"))
        self.send_header("Content-Length", str(len(data)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(data)

    # ---- the injector (inject.py): canvas port -> this hub's PipeWire, or the satellite that has the port
    def _injections(self):
        out = [dict(i, host=self.dep.cfg.name) for i in self.injector.active()]
        for host in sorted({h for h, _ in Handler.inject_remote.values()}):
            c = self.inv.sats.get(host)
            try:
                code, r = sat_http("GET", f"{c.url}/api/dsp/inject", timeout=2) if c else (0, None)
                live = {i["id"]: i for i in (r or {}).get("injections") or []} if code == 200 else {}
            except Exception:
                live = {}
            for hid, (h, rid) in list(Handler.inject_remote.items()):
                if h == host:
                    if rid in live:
                        out.append(dict(live[rid], id=hid, host=host))
                    else:
                        Handler.inject_remote.pop(hid, None)           # ended there
        return out

    def _inject_start(self, b):
        try:
            t = INJ.resolve_input(self.dep, b.get("block"), b.get("port"))
            args = dict(kind=b.get("kind") or "white", level_db=b.get("level_db", INJ.DEFAULT_DB),
                        freq_hz=b.get("freq_hz") or 1000, duration_s=b.get("duration_s") or 30)
            if t["host"] == self.dep.cfg.name:
                return self._send(200, dict(self.injector.start(t["node"], t["ports"], t["label"], **args), host=t["host"]))
            c = self.inv.sats.get(t["host"])
            if not c or not c.ok:
                raise INJ.InjectError(f"{t['label']} is on {t['host']}, which does not answer now")
            if not c.trusted:
                raise INJ.InjectError(f"{t['host']}: {NOT_PAIRED}")
            try:
                code, r = c.call("POST", "/api/dsp/inject", dict(args, node=t["node"], ports=t["ports"], label=t["label"]), timeout=10)
            except urllib.error.HTTPError as e:
                raise INJ.InjectError(f"{t['host']}: {http_error(e)}")
            except Exception as e:
                raise INJ.InjectError(f"{t['host']}: {e} (owl-node there older than 0.11?)")
            hid = f"{t['host']}:{r['id']}"
            Handler.inject_remote[hid] = (t["host"], r["id"])
            return self._send(200, dict(r, id=hid, host=t["host"]))
        except INJ.InjectError as e:
            return self._send(400, {"ok": False, "error": str(e)})

    def _inject_remote_call(self, hid, method, body=None):
        host, rid = Handler.inject_remote[hid]
        c = self.inv.sats.get(host)
        if c is None:
            raise INJ.InjectError(f"{host} is no longer a node of this hub")
        try:
            code, r = c.call(method, f"/api/dsp/inject/{rid}", body)
        except urllib.error.HTTPError as e:
            raise INJ.InjectError(http_error(e))
        except Exception as e:
            raise INJ.InjectError(f"{host}: {e}")
        if method == "DELETE":
            Handler.inject_remote.pop(hid, None)
        return dict(r, id=hid, host=host)

    def _inject_level(self, iid, level_db):
        try:
            if level_db is None:
                raise INJ.InjectError("give level_db")
            if iid in Handler.inject_remote:
                return self._send(200, self._inject_remote_call(iid, "POST", {"level_db": level_db}))
            return self._send(200, self.injector.set_level(iid, level_db))
        except INJ.InjectError as e:
            return self._send(400, {"ok": False, "error": str(e)})

    def _inject_stop(self, iid):
        try:
            if iid in Handler.inject_remote:
                return self._send(200, self._inject_remote_call(iid, "DELETE"))
            return self._send(200, self.injector.stop(iid))
        except INJ.InjectError as e:
            return self._send(404, {"ok": False, "error": str(e)})

    def _restore(self, bundle, keep_names=False):
        """A hub backup -> this hub: files, nodes re-paired with this hub's registry, design re-applied. keep_names: the
        old hub stays on as a node, so the design keeps its name (its blocks wait for it until it is paired)."""
        hub = self.dep.cfg.name
        me = {self.dep.cfg.ip, self._public_host().rsplit(":", 1)[0], "127.0.0.1", "localhost", hub}
        paired = {}
        with KEYS:                                      # no key is on its way while the book changes
            book = self.inv.book
            if book is None:
                book = Handler.book = self.inv.book = NodeBook()
            summary = book.replace(lambda: BK.restore(bundle, hub, keep_names=keep_names))
            for e in book.entries():
                try:
                    r = book.add(e["url"], hub, self._registry_url(), self._hub_url(), me, expect=e["host"])
                    paired[e["host"]] = "paired" if r.get("paired") else f"added, not paired: {r.get('pair_error')}"
                except Exception as err:                # (one odd machine must not stop the restore)
                    paired[e["host"]] = f"not paired now: {err if isinstance(err, NodeError) else type(err).__name__}"
        summary["nodes"] = paired
        design = read_json(DESIGN, None)
        if design:
            self.inv.time = 0
            try:
                self.inv.refresh(0)
                r = self.dep.apply(design, rollback=False, reason="restore", strict=False)
                summary["deploy"] = {"ok": True, "pending": sorted((r or {}).get("pending") or [])}
            except DeployError as err:
                summary["deploy"] = {"ok": False, "error": str(err)}
        log(f"restored the backup of hub {summary['from_hub']!r}: {', '.join(summary['restored'])}; nodes {paired}")
        return dict(summary, ok=True)

    def do_DELETE(self):
        p = urlsplit(self.path).path
        try:
            if p.startswith("/api/dsp/nodes/"):
                host = unquote(p[len("/api/dsp/nodes/"):])
                r = self.book.remove(host)
                self.inv.drop_satellite(host)
                n = sum(1 for b in (self.dep.design or {}).get("blocks") or [] if b.get("host") == host)
                if n:
                    r["warning"] = f"the deployed design still places {n} block(s) on {host}; they stay pending until it is added again"
                log(f"node {host} removed from the designer")
                return self._send(200, r)
            if p.startswith("/api/dsp/presets/"):
                return self._send(200, self.ctl.delete_preset(unquote(p[len("/api/dsp/presets/"):])))
            if p.startswith("/api/dsp/inject/"):
                return self._inject_stop(p[len("/api/dsp/inject/"):])
            if p.startswith("/api/dsp/sounds/"):
                try:
                    name = unquote(p[len("/api/dsp/sounds/"):])
                    self.player.stop_sound(name)
                    r = self.sounds.delete(name)
                except SND.SoundError as e:
                    return self._send(404, {"ok": False, "error": str(e)})
                self._sounds_changed(f"deleted {name}")
                return self._send(200, r)
        except DeployError as e:
            return self._send(409, {"ok": False, "error": str(e)})
        self._send(404, {"error": "not found"})

    def do_POST(self):
        p = urlsplit(self.path).path
        if p == "/api/dsp/sounds":
            return self._sound_upload()
        try:
            b = self._body()
            if p == "/api/dsp/announce":
                return self._announce(b or {})
            if p == "/api/dsp/client":
                return self._client(b or {})
            if p == "/api/dsp/tv":
                return self._tv_add(b)
            if p == "/api/dsp/join":
                pw, e = self.joins.make()
                log(f"join: a pass for one machine ({e['id']}), good for {JOIN.TTL_S // 60} minutes")
                return self._send(200, dict(e, ok=True, line=f"curl -fsSL http://{self.dep.cfg.ip}:{WEB_PORT}/join/{pw} | bash"))
            if p.startswith("/api/dsp/join/"):
                return self._join_post(*p[len("/api/dsp/join/"):].partition("/")[::2], b or {})
            if p == "/api/dsp/nodes":
                try:
                    me = {self.dep.cfg.ip, self._public_host().rsplit(":", 1)[0], "127.0.0.1", "localhost", self.dep.cfg.name}
                    r = self.book.add(b.get("address") or b.get("url"), self.dep.cfg.name, self._registry_url(), self._hub_url(), me,
                                      code=(str(b.get("code")).strip() or None) if b.get("code") is not None else None,
                                      alive=self._answers)
                except NodeError as e:
                    return self._send(400, {"ok": False, "error": str(e)})
                self.inv.time = 0
                log(f"node {r['host']} added by address ({r['url']}, owl-node {r.get('version')}, paired: {r['paired']})")
                return self._send(200, r)
            if p == "/api/dsp/inject":
                return self._inject_start(b)
            if p.startswith("/api/dsp/inject/"):
                return self._inject_level(p[len("/api/dsp/inject/"):], b.get("level_db"))
            if p == "/api/dsp/restore":
                if not auth.code_ok(b.get("code")):
                    log(f"refused a restore from {self.client_address[0]}: no pairing code of this hub")
                    return self._send(401, {"ok": False, "error": "a restore replaces this hub's designs, nodes and keys: send this "
                                                                  "hub's pairing code with it ({\"code\": ..., \"backup\": ...}; "
                                                                  "install.sh --pairing-code shows it there)"})
                bundle = self._links().backup(b.get("backup"), self._links().reveal)
                return self._send(200, self._restore(bundle, keep_names=bool(b.get("keep_names"))))
            if p == "/api/dsp/plan":
                design = self._links().reveal(b.get("design") or b)
                r = self.dep.plan(design, strict=not b.get("allow_missing"))
                v = self.ctl.validate(design)
                r["warnings"] = (r.get("warnings") or []) + v["warnings"]
                r["renames"] = v["renames"]
                return self._send(200, r)
            if p == "/api/dsp/deploy":
                design = b.get("design") or b
                try:
                    r = self.dep.apply(self._links().reveal(design), keep_prev=bool(b.get("keep_prev")), strict=not b.get("allow_missing"))
                    return self._send(200, dict(r, hidden=self._links().typed(design)))
                except DeployError as e:
                    return self._send(409, {"ok": False, "error": str(e), "rolled_back": self.dep.design is not None})
            if p == "/api/dsp/rollback":
                try:
                    return self._send(200, self.dep.rollback())
                except DeployError as e:
                    return self._send(409, {"ok": False, "error": str(e)})
            if p == "/api/dsp/clear":
                return self._send(200, self.dep.remove_all())
            if p == "/api/dsp/control":
                try:
                    blk = next((x for x in (self.dep.design or {}).get("blocks") or [] if x.get("id") == b["block"]), {})
                    value = self._links().param(blk.get("type"), b["param"], b["value"])
                    return self._send(200, self.dep.set_param(b["block"], b["param"], value, source=b.get("source") or "api"))
                except DeployError as e:
                    return self._send(409, {"ok": False, "error": str(e)})
            if p == "/api/dsp/controls/set":
                try:
                    return self._send(200, self.ctl.set(b.get("key") or b.get("name"), b.get("value"), fade_s=float(b.get("fade_s") or 0),
                                                        source=b.get("source") or "api"))
                except DeployError as e:
                    return self._send(409, {"ok": False, "error": str(e)})
            if p == "/api/dsp/picture":                 # {screen, source} or {screen, cast}: block ids; null = nothing, no phone
                what = [k for k in ("source", "cast") if k in b] if isinstance(b, dict) else []
                if len(what) != 1 or not isinstance(b.get("screen"), str) or not isinstance(b[what[0]], (str, type(None))):
                    return self._send(400, {"ok": False, "error": "a screen and a source or a cast (null = nothing) are needed"})
                try:
                    return self._send(200, (self.ctl.route_picture if what == ["source"] else self.ctl.route_cast)(b["screen"], b[what[0]]))
                except DeployError as e:
                    return self._send(409, {"ok": False, "error": str(e)})
            if p == "/api/dsp/presets":
                try:
                    return self._send(200, self.ctl.save_preset(b.get("name"), b.get("keys"), b.get("fade_s") or 0, b.get("id"), b.get("values")))
                except DeployError as e:
                    return self._send(409, {"ok": False, "error": str(e)})
            if p == "/api/dsp/presets/recall":
                try:
                    return self._send(200, self.ctl.recall(b.get("preset") or b.get("name") or b.get("id"), fade_s=b.get("fade_s"), source=b.get("source") or "api"))
                except DeployError as e:
                    return self._send(409, {"ok": False, "error": str(e)})
            if p == "/api/dsp/voice/timer-alarm":
                blk = b.get("block")                     # the Voice assistant block whose satellite it is (else the hub's)
                v = self.ctl.voices.by_block(blk) if (blk and self.ctl.voices) else self.ctl.voice
                if not v:
                    return self._send(404, {"ok": False, "error": "the voice satellite is not running (OWL_VOICE off?)" if not blk
                                            else f"no voice assistant for block {blk!r}"})
                kw = {k: b[k] for k in ("alarm", "sound", "say", "tts", "tts_voice") if k in b}
                try:
                    return self._send(200, v.set_timer_alarm(source=b.get("source") or "api", **kw))
                except ValueError as e:
                    return self._send(400, {"ok": False, "error": str(e)})
            if p == "/api/dsp/voice/forget":
                blk = b.get("block")                     # 0.14: the Voice assistant block whose satellite forgets
                v = self.ctl.voices.by_block(blk) if (blk and self.ctl.voices) else self.ctl.voice
                if not v:
                    return self._send(404, {"ok": False, "error": "the voice satellite is not running (OWL_VOICE off?)" if not blk
                                            else f"no voice assistant for block {blk!r}"})
                try:
                    return self._send(200, v.forget_ha())
                except ValueError as e:
                    return self._send(409, {"ok": False, "error": str(e)})
        except websec.BodyError as e:
            return self._send(e.code, {"ok": False, "error": str(e)})
        except (KeyError, ValueError, TypeError) as e:
            return self._send(400, {"error": f"bad request: {e}"})
        except Exception as e:
            return self._send(500, {"error": f"{type(e).__name__}: {e}"})
        self._send(404, {"error": "not found"})


def main():
    cfg = config.Node()
    mode = os.environ.get("OWL_DSP_MODE") or ("hub" if "hub" in cfg.roles else "satellite")
    if mode == "satellite":
        return satellite_main(cfg)
    reg = os.environ.get("OWL_REGISTRY") or (cfg.registries or [None])[0]
    if not reg:
        sys.exit("dsp needs registry: in node.yaml (the hub's own) or OWL_REGISTRY")
    port = int(os.environ.get("OWL_DSP_PORT") or (cfg.raw.get("dsp") or {}).get("port", 8362))
    auth.tighten()
    log(f"keys: {auth.key_id(auth.node_secret())} (each node gets a key made from it), house key {auth.key_id(auth.house_key())} (nodes from before 0.15)")
    types = B.load()
    ctl = Controller(reg)
    inv = Inventory(cfg, ctl)
    inv.book = NodeBook()
    sap = None
    if os.environ.get("OWL_SAP", "on") not in ("off", "0", "no"):
        sap = SAP.Listener(cfg.ip, log=log)            # third-party AES67 streams (Dante, ...) announced over SAP
        inv.sap = sap.dir
    taps = Taps()
    dep = Deployer(cfg, inv, types, taps, ctl)
    clients = Clients(log=log)                          # the face and any other program that belongs to a block
    areas = Areas(log=log)                              # Home Assistant's rooms, for the Room picker (cached a minute)
    controls = Controls(dep, types, inv, cfg)
    controls.health = HL.Health(dep, inv)
    library = SND.Library()

    def sound_changed(bid, playing, source):
        controls.bus.publish({"type": "sound", "block": bid, "playing": playing, "source": source})
    player = SND.Player(dep, library, log=log, on_change=sound_changed)
    controls.sounds, controls.player = library, player
    Handler.sounds, Handler.player = library, player
    mqtt = Bridge(controls, cfg, controller_port=WEB_PORT)
    voice = None
    if os.environ.get("OWL_VOICE", "on") not in ("off", "0", "no"):
        voice = VoiceSet(cfg, dep, controls.bus)       # the original satellite + one per other room's Voice assistant
        controls.voice, controls.voices = voice.primary, voice
        voice.primary.alarm_ringing = lambda: bool(player.status())    # she listens harder while an alarm rings
        voice.on_change = controls.voices_changed
        voice.sync(notify=False)                        # the restored design's rooms, before the first listing
        controls.refresh(force=True)
    Handler.dep, Handler.inv, Handler.types, Handler.ctl, Handler.mqtt = dep, inv, types, controls, mqtt
    Handler.clients = clients
    Handler.areas = areas
    Handler.book, Handler.registry = inv.book, reg
    auth.pairing_code()                            # a restore needs it (install.sh reads it here)
    srv = ThreadingHTTPServer(("0.0.0.0", port), Handler)
    srv.daemon_threads = True
    links = Handler.links = Links(types, dep.saved_designs)
    stopping = []

    def stop(*_):
        stopping.append(1)
        threading.Thread(target=srv.shutdown, daemon=True).start()      # (it waits for the loop this handler interrupted)
    signal.signal(signal.SIGTERM, stop)
    signal.signal(signal.SIGINT, stop)
    log(f"owl-node {VERSION} dsp on :{port}, hub {cfg.name}, registry {reg}, {len(types)} block types "
        f"({', '.join(sorted(types))}), blocks dir {next((d for d in B.BLOCK_DIRS if os.path.isdir(d)), '?')}, "
        f"mqtt {'-> ' + mqtt.status()['broker'] if mqtt.conf else 'off (no OWL_MQTT_URL / mqtt.json)'}")
    mqtt.start()
    if voice:
        voice.start()
    if sap:
        sap.start()
    Handler.sap = sap
    screens = controls.screens = Screens(dep, types, Home(), log=log, on_change=lambda bid: controls.bus.publish({"type": "screen", "block": bid}),
                                         port=lambda host: (((HDMI.reported(getattr(inv._probes.get(host), "status", None)) or {}).get("connected")) or {}).get("input"))
    screens.start()

    def loop():
        while not stopping:
            try:
                dep.reconcile()
            except Exception as e:
                log(f"reconcile: {type(e).__name__}: {e}")
            time.sleep(2)
    threading.Thread(target=loop, daemon=True).start()
    threading.Thread(target=push_backups, args=(cfg, inv, stopping, 30, links), daemon=True).start()
    try:
        srv.serve_forever()
    finally:
        Handler.injector.stop_all()
        player.stop_all()
        if voice:
            voice.stop()
        screens.stop()
        mqtt.stop()
        controls.stop()
        dep.stop()
        log("stopped")


BACKUP_PUSHED = {}       # satellite host -> {digest, at, error}: GET /api/dsp/status shows it


def push_backups(cfg, inv, stopping, every=30, links=None):
    """Keep the hub's backup on every node added in the designer (sent when it changed or the node lacks it), without
    the cameras' links, and give every node a key of its own. Nodes merely found in the registry get neither."""
    while not stopping:
        soon = False
        try:
            if inv.book is not None:
                soon = inv.book.ensure_keys(inv.sats, cfg.name, log=lambda m: print(time.strftime("%H:%M:%S"), m, flush=True))
            bundle = BK.make(cfg.name)
            if links is not None:
                bundle = links.backup(bundle, links.hide)
            dig = BK.digest(bundle)
            for host, c in list(inv.sats.items()):
                if not c.ok or not c.trusted or (BACKUP_PUSHED.get(host) or {}).get("digest") == dig:
                    continue
                try:
                    code, r = c.call("PUT", "/api/dsp/hub-backup", bundle)
                    BACKUP_PUSHED[host] = {"digest": dig if code == 200 else None, "at": time.time(),
                                           "error": None if code == 200 else f"HTTP {code} (owl-node there older than 0.8?)"}
                except urllib.error.HTTPError as e:
                    BACKUP_PUSHED[host] = {"digest": None, "at": time.time(), "error": http_error(e)}
                except Exception as e:
                    BACKUP_PUSHED[host] = {"digest": None, "at": time.time(), "error": f"{type(e).__name__}: {e}"}
        except Exception as e:
            log(f"backup push: {type(e).__name__}: {e}")
        for _ in range(min(3, every) if soon else every):
            if stopping:
                return
            time.sleep(1)


def satellite_main(cfg):
    port = int(os.environ.get("OWL_DSP_PORT") or (cfg.raw.get("dsp") or {}).get("port", 8362))
    auth.tighten()
    auth.pairing_code()                            # install.sh shows it; the hub's designer asks for it
    log(f"pairing: {auth.state()}" + (f" with hub {(auth.pairing() or {}).get('hub_name')}" if auth.pairing() else
                                      f" (the pairing code is in {os.path.join(config.STATE_DIR, 'pairing-code')}; install.sh shows it)"))
    taps = Taps()
    sd = ShareDeployer(cfg, taps)
    SatHandler.sd = sd
    SatHandler.tv = HDMI.Tv(config.STATE_DIR)
    srv = ThreadingHTTPServer(("0.0.0.0", port), SatHandler)
    srv.daemon_threads = True
    stopping = []

    def stop(*_):
        stopping.append(1)
        threading.Thread(target=srv.shutdown, daemon=True).start()      # (it waits for the loop this handler interrupted)
    signal.signal(signal.SIGTERM, stop)
    signal.signal(signal.SIGINT, stop)
    log(f"owl-node {VERSION} dsp (satellite mode) on :{port}, node {cfg.name}: share {sd.share.get('digest')} "
        f"of {sd.share.get('design')!r} ({len(sd.share.get('procs') or {})} block process(es), {len(sd.share.get('links') or [])} link(s))")

    def loop():
        while not stopping:
            try:
                sd.reconcile()
            except Exception as e:
                log(f"reconcile: {type(e).__name__}: {e}")
            time.sleep(2)
    threading.Thread(target=loop, daemon=True).start()
    try:
        srv.serve_forever()
    finally:
        sd.stop()
        log("stopped")
