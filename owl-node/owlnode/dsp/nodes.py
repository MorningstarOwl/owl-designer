"""E1: nodes added by address. The household types a machine's address (192.0.2.20 or 192.0.2.20:8362) in the
designer; the hub checks that an owl-node dsp role answers there, pairs it (the node's agent then registers with this
hub's registry, which is what makes cross-host wires possible: AES67 senders/receivers are found there) and keeps
polling it, so its PipeWire inputs and outputs appear on the canvas. Kept in /var/lib/owl-node/dsp-nodes.json:

  {"nodes": [{"host", "url", "label", "added_at", "salt", "pending"}], "removed": ["<host>", ...]}

`salt` makes the node's own key (auth.node_key). A node added before nodes had their own has none and holds the house key,
until ensure_keys() gives it one. `pending` is a list of the salts of other keys it may hold: one on its way there is written down before it is sent,
so when the answer is lost, or this hub stops in between, ensure_keys() finds out. They only serve to recognise a node. Every
key that is sent is a new one: whoever was offered one under a node's name must not know the key the node gets later.

`removed` hides a node from registry discovery too (it may stay registered through its own node.yaml), until it is
added again. Nodes found through the registry (D3) are shown, but only nodes added here are trusted with a key,
shares and backups (auth.py).

Pairing (0.14): the hub sends the node's key with the node's pairing code; the node keeps the key and from then on
accepts the hub's calls only with it. A node paired before 0.14 holds no key: ensure_keys() hands it one of its own from
this hub's address, which such a node still trusts.

The house key itself is never handed to anyone, and used as a password only towards a machine that has just proved it holds
it (proves_key): whoever adds a machine here, or answers under a known one's name, learns nothing that opens another."""
import os, re, secrets, socket, threading, time, urllib.error
from urllib.parse import urlsplit

from ..config import STATE_DIR, atomic_write, read_json
from . import auth
from .satellite import http, http_error

KEYS = threading.RLock()        # one handover of keys at a time: ensure_keys, add, and a restore, which swaps the book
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


def proves(url, salts):
    """-> (the address (http://ip:port) at which a machine just proved that it holds the key made with one of `salts`, that
    salt), or None. Salt None is the house key. It shows that without showing the key (auth.move_proof); the proof names the
    address it was asked at, so nobody can pass on another's. Send what the proof was for to that address: a name may lead
    elsewhere next time."""
    try:
        u = urlsplit(url)
        ip = socket.getaddrinfo(u.hostname, None, socket.AF_INET)[0][4][0]
        nonce = secrets.token_hex(16)
        at = f"http://{ip}:{u.port or DSP_PORT}"
        code, st = http("GET", f"{at}/api/dsp/status?challenge={nonce}", timeout=3)
    except Exception:
        return None
    if code != 200 or not isinstance(st, dict) or st.get("challenge") != nonce:
        return None
    return next(((at, salt) for salt in salts if auth.move_proof_ok(nonce, ip, st.get("proof"), salt)), None)


def proves_key(url, salt=None):
    """The address at which a machine just proved that it holds the key made with `salt` (none: the house key), or None."""
    got = proves(url, [salt])
    return got[0] if got else None


def known_salts(n):
    """The salts of the keys the node of this book entry may hold (None: the house key), the one it should hold first."""
    return list(dict.fromkeys([n.get("salt"), *(n.get("pending") or [])]))


class NodeBook:
    def __init__(self):
        self.lock = threading.Lock()
        d = read_json(NODES_FILE, None) or {}
        self.nodes = {n["host"]: n for n in d.get("nodes") or [] if n.get("host") and n.get("url")}
        self.removed = set(d.get("removed") or [])
        self.retired = False                            # a restore put another book in its place (server._restore)

    def _save(self):
        atomic_write(NODES_FILE, {"nodes": sorted(self.nodes.values(), key=lambda n: n["host"]), "removed": sorted(self.removed)})

    def entries(self):
        with self.lock:
            return [dict(n) for n in self.nodes.values()]

    def salts(self, host):
        with self.lock:
            return known_salts(self.nodes.get(host) or {})

    def _pend(self, host, salt):
        """`salt`, about to be sent to a node of the book, on disk first. -> False: the node is not in the book any more."""
        with self.lock:
            n = self.nodes.get(host)
            if n is None:
                return False
            n["pending"] = [salt, *(n.get("pending") or [])][:20]
            self._save()
        return True

    def _refused(self, host, salt):
        """The machine there clearly did not take it: no node holds that key."""
        with self.lock:
            n = self.nodes.get(host)
            if n and salt in (n.get("pending") or []):
                n["pending"].remove(salt)
                self._save()

    def _has(self, host, salt):
        """The node holds the key of `salt` now. What it held before stays known, should it have been another machine."""
        with self.lock:
            n = self.nodes.get(host)
            if n is None:
                return False
            n["pending"] = [x for x in known_salts(n) if x and x != salt]
            n["salt"] = salt
            self._save()
        return True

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

    def pair(self, url, hub_name, registry, hub_url, code=None, salt=None, holds=None):
        """PUT the pairing (registry, hub, the node's own key; the pairing code when given) on the node. -> (paired, error, refused).
        refused: it said no to this key, so it does not hold it. Without an answer that is not known.
        `holds` goes in Authorization: the key the node holds now (none: the one it gets), so it accepts a re-pair without
        the code."""
        if not salt:
            raise ValueError("a node gets a key of its own, never the house key")
        key = auth.node_key(salt)
        body = {"registry": registry, "hub": hub_url, "hub_name": hub_name, "key": key}
        if code:
            body["code"] = code
        try:
            status, r = http("PUT", f"{url}/api/dsp/pair", body, timeout=5, token=holds or key)
            if status == 200 and bool((r or {}).get("ok")):
                return True, None, False
            return False, (r or {}).get("error") if isinstance(r, dict) else f"HTTP {status}", False
        except urllib.error.HTTPError as e:
            return False, http_error(e), e.code in (400, 401, 403)
        except Exception as e:
            return False, f"{type(e).__name__}: {str(e)[:80]}", False

    def add(self, addr, hub_name, registry, hub_url, hub_addrs=(), code=None, alive=None):
        """`alive(host)`: does the machine the book has under that name answer? Then another one cannot take the name."""
        url, st = self.probe(addr, hub_name, hub_addrs)
        with KEYS:
            return self._add(url, st, hub_name, registry, hub_url, code, alive)

    def _add(self, url, st, hub_name, registry, hub_url, code, alive):
        host = st["host"]
        with self.lock:
            was = self.nodes.get(host)
        if was and alive and was["url"].rstrip("/") != url and alive(host):
            raise NodeError(f"another machine is called {host} already ({was['url']}): give this one a name of its own "
                            "(install.sh --name)")
        # a key of its own: the one it holds, if it proves that it does, else a new one (which the node takes with its
        # code, or from the hub it was paired with before nodes had keys). The name alone proves nothing.
        got = proves(url, known_salts(was)) if was and not code else None
        at, salt = got or (url, None)
        holds, new = auth.node_key(salt) if got else None, not salt
        salt = salt or auth.new_salt()
        if was and new:
            self._pend(host, salt)
        paired, pair_error, refused = self.pair(at, hub_name, registry, hub_url, code, salt, holds)
        if was and new and refused:
            self._refused(host, salt)
        if not paired and st.get("auth") is not None:
            # a node of 0.14 or later refused: unpaired, it would only ever show up, never run anything
            raise NodeError(f"{st.get('label') or host}: {pair_error}")
        if pair_error and ("404" in str(pair_error) or "not found" in str(pair_error)):
            pair_error = f"owl-node {st.get('version')} there cannot be paired yet (update it); it keeps the registry of its own node.yaml"
        with self.lock:
            self.nodes[host] = {"host": host, "url": url, "label": st.get("label") or host, "added_at": time.time(), "salt": salt,
                                "pending": [x for x in known_salts(self.nodes.get(host) or {}) if x and x != salt]}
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
            at, salt = proves(n["url"], known_salts(n)) or (n["url"], "")      # (a node from before keys goes by this hub's address)
            try:
                http("DELETE", f"{at}/api/dsp/pair", timeout=3, token=None if salt == "" else auth.node_key(salt))
            except Exception:
                pass
        return {"ok": True, "host": host, "was_added": bool(n)}

    def ensure_keys(self, sats, hub_name, log=print):
        """A key of its own for every node of this book that has none yet: paired before 0.14 ('legacy', it accepts a re-pair
        from this hub's address), or added before nodes had their own, when they were given the house key. Their registry and
        hub stay what they are. A node that holds another key (a hub reinstalled without its backup) needs its pairing code:
        the designer says so (_nodes, key_ok)."""
        for e in self.entries():
            c = sats.get(e["host"])
            if c is None or not c.ok:
                continue
            kid = (c.status or {}).get("key_id") if (c.status or {}).get("auth") == "key" else None
            if (c.status or {}).get("auth") != "legacy" and (kid is None or e.get("salt") and kid == auth.key_id(auth.node_key(e["salt"]))):
                continue                                                    # nothing to do, as nearly always
            with KEYS:
                if self.retired:
                    return
                self._ensure_key(e["host"], c, c.status, kid, hub_name, log)

    def _ensure_key(self, host, c, st, kid, hub_name, log):
        with self.lock:
            e = dict(self.nodes.get(host) or {})
        if not e:
            return

        def done(salt):
            if self._has(host, salt):
                c.salt = salt
                log(f"dsp: node {host}: has a key of its own now ({auth.key_id(auth.node_key(salt))})")
        known = next((x for x in known_salts(e) if x and kid == auth.key_id(auth.node_key(x))), None) if kid else None
        if known:                                       # sent earlier, and it arrived after all
            if proves_key(e["url"], known):
                done(known)
            return
        rec, at, holds = st.get("paired") or {}, e["url"], None
        if not rec.get("registry"):
            return
        if kid:                                         # the house key is this hub's, whatever the hub was called then
            at = proves_key(e["url"]) if kid == auth.key_id(auth.house_key()) else None
            if not at:
                return
            holds = auth.house_key()
        elif rec.get("hub_name") not in (None, hub_name):
            return
        salt = auth.new_salt()
        if not self._pend(host, salt):
            return
        ok, err, refused = self.pair(at, hub_name, rec["registry"], rec.get("hub"), salt=salt, holds=holds)
        if ok or proves_key(at, salt):                  # (the answer got lost, but the node has it)
            return done(salt)
        if refused:
            self._refused(host, salt)
        log(f"dsp: node {host}: did not take its key: {err}")
