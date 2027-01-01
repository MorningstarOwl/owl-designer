"""E1: nodes added by address. The household types a machine's address (192.0.2.20 or 192.0.2.20:8362) in the
designer; the hub checks that an owl-node dsp role answers there, pairs it (the node's agent then registers with this
hub's registry, which is what makes cross-host wires possible: AES67 senders/receivers are found there) and keeps
polling it, so its PipeWire inputs and outputs appear on the canvas. Kept in /var/lib/owl-node/dsp-nodes.json:

  {"nodes": [{"host", "url", "label", "added_at", "salt"}], "removed": ["<host>", ...]}

`salt` makes the node's own key (auth.node_key); a node added before nodes had their own has none and holds the house key.

`removed` hides a node from registry discovery too (it may stay registered through its own node.yaml), until it is
added again. Nodes found through the registry (D3) are shown, but only nodes added here are trusted with a key,
shares and backups (auth.py).

Pairing (0.14): the hub sends the node's key with the node's pairing code; the node keeps the key and from then on
accepts the hub's calls only with it. A node paired before 0.14 holds no key: ensure_keys() hands it over from this
hub's address, which such a node still trusts."""
import os, re, threading, time, urllib.error
from urllib.parse import urlsplit

from ..config import STATE_DIR, atomic_write, read_json
from . import auth
from .satellite import http, http_error

NODES_FILE = os.path.join(STATE_DIR, "dsp-nodes.json")
DSP_PORT = 8362


class NodeError(Exception):
    pass


def parse_address(addr):
    """'192.0.2.20', '192.0.2.20:8362', 'http://pinode.local:8362/' -> (host, port|None)."""
    a = str(addr or "").strip()
    if not a:
        raise NodeError("type the node's address, e.g. 192.0.2.20 or 192.0.2.20:8362")
    if "://" not in a:
        a = "http://" + a
    u = urlsplit(a)
    if not u.hostname or not re.match(r"^[A-Za-z0-9.\-]+$", u.hostname):
        raise NodeError(f"{addr!r} is not an address (an IP like 192.0.2.20, optionally :port)")
    try:
        port = u.port
    except ValueError:
        raise NodeError(f"{addr!r}: the port must be a number")
    return u.hostname, port


class NodeBook:
    def __init__(self):
        self.lock = threading.Lock()
        d = read_json(NODES_FILE, None) or {}
        self.nodes = {n["host"]: n for n in d.get("nodes") or [] if n.get("host") and n.get("url")}
        self.removed = set(d.get("removed") or [])

    def _save(self):
        atomic_write(NODES_FILE, {"nodes": sorted(self.nodes.values(), key=lambda n: n["host"]), "removed": sorted(self.removed)})

    def entries(self):
        with self.lock:
            return [dict(n) for n in self.nodes.values()]

    def salt(self, host):
        with self.lock:
            return (self.nodes.get(host) or {}).get("salt")

    def is_removed(self, host):
        return host in self.removed

    def probe(self, addr, hub_name, hub_addrs=()):
        """-> (url, status) of the owl-node dsp satellite at addr, or NodeError saying what answered instead."""
        host, port = parse_address(addr)
        ports = [port] if port else [DSP_PORT]
        if port and port != DSP_PORT:
            ports.append(DSP_PORT)                 # someone typed the agent's 8360 or the controller's 8361
        why = []
        for p in ports:
            url = f"http://{host}:{p}"
            try:
                code, st = http("GET", f"{url}/api/dsp/status", timeout=3)
            except Exception as e:
                es = f"{type(e).__name__} {e}"
                why.append(f"nothing listens on :{p}" if "refused" in es.lower() else
                           f"no answer on :{p} (machine off, wrong address or a firewall?)" if "timed out" in es.lower() else
                           f"something answers on :{p}, but it is not an owl-node dsp role" if "HTTP Error" in es else
                           f":{p} {es[:80]}")
                continue
            if code == 200 and isinstance(st, dict) and st.get("mode") == "satellite":
                if st.get("host") == hub_name:
                    raise NodeError(f"{host}:{p} is this hub itself")
                return url, st
            if code == 200 and isinstance(st, dict) and "deployed" in st and host in hub_addrs:
                raise NodeError(f"{host} is this hub itself: its own devices are on the canvas already")
            if code == 200 and isinstance(st, dict) and "deployed" in st:
                raise NodeError(f"{host}:{p} is another hub (its own designer runs there), not a node")
            why.append(f":{p} answered HTTP {code} but is not an owl-node dsp role")
        hint = ("Install owl-node there with the dsp role (install.sh --roles agent,audio,dsp) and start it; "
                f"the hub talks to its dsp role on port {DSP_PORT}.")
        raise NodeError(f"No owl-node at {host}: {'; '.join(why)}. {hint}")

    def pair(self, url, hub_name, registry, hub_url, code=None, salt=None):
        """PUT the pairing (registry, hub, the node's key; the pairing code when given) on the node. -> (paired, error).
        The key also goes in Authorization, so a node that holds it already accepts a re-pair without the code."""
        key = auth.node_key(salt)
        body = {"registry": registry, "hub": hub_url, "hub_name": hub_name, "key": key}
        if code:
            body["code"] = code
        try:
            status, r = http("PUT", f"{url}/api/dsp/pair", body, timeout=5, token=key)
            if status == 200 and bool((r or {}).get("ok")):
                return True, None
            return False, (r or {}).get("error") if isinstance(r, dict) else f"HTTP {status}"
        except urllib.error.HTTPError as e:
            return False, http_error(e)
        except Exception as e:
            return False, f"{type(e).__name__}: {str(e)[:80]}"

    def add(self, addr, hub_name, registry, hub_url, hub_addrs=(), code=None, alive=None):
        """`alive(host)`: does the machine the book has under that name answer? Then another one cannot take the name."""
        url, st = self.probe(addr, hub_name, hub_addrs)
        host = st["host"]
        with self.lock:
            was = self.nodes.get(host)
        if was and alive and was["url"].rstrip("/") != url and alive(host):
            raise NodeError(f"another machine is called {host} already ({was['url']}): give this one a name of its own "
                            "(install.sh --name)")
        # a key of its own: a new one for a machine that is new here or shows its code, else the one it holds (an entry
        # without a salt: the house key, from before nodes had their own)
        salt = was.get("salt") if was and not code else auth.new_salt()
        paired, pair_error = self.pair(url, hub_name, registry, hub_url, code, salt)
        if not paired and st.get("auth") is not None:
            # a node of 0.14 or later refused: unpaired, it would only ever show up, never run anything
            raise NodeError(f"{st.get('label') or host}: {pair_error}")
        if pair_error and ("404" in str(pair_error) or "not found" in str(pair_error)):
            pair_error = f"owl-node {st.get('version')} there cannot be paired yet (update it); it keeps the registry of its own node.yaml"
        with self.lock:
            self.nodes[host] = {"host": host, "url": url, "label": st.get("label") or host, "added_at": time.time(),
                                **({"salt": salt} if salt else {})}
            self.removed.discard(host)
            self._save()
        return {"ok": True, "host": host, "url": url, "label": st.get("label") or host, "version": st.get("version"),
                "paired": paired, "pair_error": pair_error, "roles": st.get("roles")}

    def move(self, host, url):
        """A node of the book answers at another address now (DHCP gave it a new one, it went from its cable to
        Wi-Fi): keep its entry, point it there. The caller checked it is the same node (auth.move_proof_ok)."""
        with self.lock:
            n = self.nodes.get(host)
            if not n or n["url"] == url:
                return False
            n["url"], n["moved_at"], n["moved_from"] = url, time.time(), n["url"]
            self._save()
        return True

    def remove(self, host):
        with self.lock:
            n = self.nodes.pop(host, None)
            self.removed.add(host)
            self._save()
        if n:
            try:
                http("DELETE", f"{n['url']}/api/dsp/pair", timeout=3, token=auth.node_key(n.get("salt")))
            except Exception:
                pass
        return {"ok": True, "host": host, "was_added": bool(n)}

    def ensure_keys(self, sats, hub_name, log=print):
        """Hand the house key to nodes of this book that answer without one: paired before 0.14 ('legacy'), which accept
        a re-pair from this hub's address. Their registry and hub stay what they are. A node that holds another key (a
        hub reinstalled without its backup) needs its pairing code: the designer says so (_nodes, key_ok)."""
        mine = auth.key_id(auth.house_key())
        for e in self.entries():
            c = sats.get(e["host"])
            st = (c.status or {}) if c is not None and c.ok else {}
            rec = st.get("paired") or {}
            if st.get("auth") != "legacy" or rec.get("hub_name") not in (None, hub_name) or not rec.get("registry"):
                continue
            ok, err = self.pair(e["url"], rec.get("hub_name") or hub_name, rec["registry"], rec.get("hub"))
            log(f"dsp: node {e['host']}: house key {mine} {'handed over' if ok else 'not accepted: ' + str(err)}")
