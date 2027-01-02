"""E1: nodes added by address. The household types a machine's address (192.0.2.20 or 192.0.2.20:8362) in the
designer; the hub checks that an owl-node dsp role answers there, pairs it (the node's agent then registers with this
hub's registry, which is what makes cross-host wires possible: AES67 senders/receivers are found there) and keeps
polling it, so its PipeWire inputs and outputs appear on the canvas. Kept in /var/lib/owl-node/dsp-nodes.json:

  {"nodes": [{"host", "url", "label", "added_at", "salt", "trust", "pending", "before"}], "removed": ["<host>", ...]}

`salt` makes the node's own key (auth.node_key). A node added before nodes had their own has none and holds the house key,
until ensure_keys() gives it one. Every key that is sent is a new one: whoever was offered one under a node's name must not
know the key the node gets later.

`trust` says how the machine that holds the key came by it:
  (none)     not known yet: an entry of an older version, until the node proves its key for the first time
  "proved"   with its pairing code, or it had proved an earlier key. Only that key counts from then on
  "claimed"  it said it was paired before nodes had keys, which anyone can say. So whoever holds what the node held before
             (the house key, or the key of the salt in `before`) can still take its place

`pending`: the salts of keys that were sent and whose answer did not come: written down first, so when it is lost, or this hub
stops in between, ensure_keys() finds out. None is dropped for lack of room: after MAX_OFFERS no more are sent.

One name, two machines (NodeBook._taken): the one that shows more keeps or gets it (claim: the key the node held all along, before
one that was offered to whoever was there, before none). A tie goes to the one where the book says, unless both are the same run.

`removed` hides a node from registry discovery too (it may stay registered through its own node.yaml), until it is
added again. Nodes found through the registry (D3) are shown, but only nodes added here are trusted with a key,
shares and backups (auth.py).

Pairing (0.14): the hub sends the node's key with the node's pairing code; the node keeps the key and from then on
accepts the hub's calls only with it. A node paired before 0.14 holds no key: ensure_keys() hands it one of its own from
this hub's address, which such a node still trusts.

The house key itself is never handed to anyone, and used as a password only towards a machine that has just proved it holds
it (proves_key): whoever adds a machine here, or answers under a known one's name, learns nothing that opens another."""
import os, re, socket, threading, time, urllib.error
from urllib.parse import urlsplit

from ..config import STATE_DIR, atomic_write, read_json
from . import auth
from .satellite import ask, http, http_error

KEYS = threading.RLock()        # one handover of keys at a time: ensure_keys, add, and a restore, which replaces the book
MAX_OFFERS = 20                 # unanswered keys to one node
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
    """-> (address, salt) of the machine at url, when it just proved that it holds the key of one of `salts` (satellite.ask), or None."""
    try:
        at, _, _, proved = ask(url)
    except Exception:
        return None
    return next(((at, salt) for salt in salts if proved(salt)), None)


def proves_key(url, salt=None):
    """The address at which a machine just proved that it holds the key made with `salt` (none: the house key), or None."""
    got = proves(url, [salt])
    return got[0] if got else None


def before(n):
    """The salt of the key the node held before somebody claimed its place, or the one it has (None: the house key)."""
    return n.get("before") if n.get("trust") == "claimed" else n.get("salt")


def known_salts(n):
    """The salts of the keys the node of this book entry may hold (None: the house key), the one it should hold first."""
    return list(dict.fromkeys([n.get("salt"), *(n.get("pending") or []), before(n)]))


def settled(n, salt, trust):
    """What the entry says about its keys once the machine there has proved the one of `salt`."""
    if trust == "proved":
        return {"salt": salt, "trust": trust, "pending": [], "before": None}
    had = [n["salt"]] if n.get("trust") and n.get("salt") else []               # (the real node may be the one that holds it)
    return {"salt": salt, "trust": trust, "pending": [x for x in dict.fromkeys(had + (n.get("pending") or [])) if x != salt], "before": before(n)}


def claim(url, n):
    """What the machine at url can show for being the node of entry n: (2: it holds the key the node held all along, 1: one that was
    sent to whoever was there, 0: nothing; its status; [the salt of that key]), or None without a proper answer. Several nodes may
    still hold the house key, so that one counts only under the node's name."""
    try:
        _, code, st, proved = ask(url)
    except Exception:
        return None
    if code != 200 or not isinstance(st, dict):
        return 0, {}, []
    has = [x for x in known_salts(n) if (x or st.get("host") == n["host"]) and proved(x)][:1]       # (a machine holds one key)
    return (2 if has == [before(n)] else 1) if has else 0, st, has


def trust_in(n, salt):
    """How far to trust a machine that proved the key of `salt`, one of known_salts(n)."""
    if salt is None or salt == n.get("before") or n.get("trust") == "proved":
        return "proved"
    return n.get("trust") or "proved" if salt == n.get("salt") else "claimed"


def same_address(a, b):
    """Do two addresses of a book lead to one and the same: a name and the IP it stands for?"""
    def where(url):
        u = urlsplit(url)
        return {(x[4][0], u.port or DSP_PORT) for x in socket.getaddrinfo(u.hostname, None, socket.AF_INET)}
    try:
        return bool(where(a) & where(b))
    except (OSError, ValueError):
        return False


class NodeBook:
    def __init__(self):
        self.lock = threading.Lock()
        self.told = set()
        self.unproved = {}          # host -> how many more short rounds: it took a key but did not prove it yet
        self._load()

    def _load(self):
        d = read_json(NODES_FILE, None) or {}
        self.nodes = {n["host"]: n for n in d.get("nodes") or [] if n.get("host") and n.get("url")}
        self.removed = set(d.get("removed") or [])

    def replace(self, write):
        """`write()` puts another book in the file (a restore): this one goes on with what is there then. -> what it returns"""
        with KEYS, self.lock:
            try:
                return write()
            finally:
                self._load()

    def _save(self):
        atomic_write(NODES_FILE, {"nodes": sorted(self.nodes.values(), key=lambda n: n["host"]), "removed": sorted(self.removed)})

    def entries(self):
        with self.lock:
            return [dict(n) for n in self.nodes.values()]

    def salts(self, host):
        with self.lock:
            return known_salts(self.nodes.get(host) or {})

    def movers(self, host):
        """Salts whose key shows that a machine at another address is this node: not one that was merely offered to somebody."""
        with self.lock:
            n = self.nodes.get(host) or {}
            return known_salts(n) if n.get("trust") == "proved" else list(dict.fromkeys([n.get("salt"), before(n)]))

    def holds(self, host):
        """-> (salt, whether the node has proved a key): what SatClient needs to call it."""
        with self.lock:
            n = self.nodes.get(host) or {}
            return n.get("salt"), bool(n.get("trust"))

    def _pend(self, host, salt, held=()):
        """`salt`, about to be sent to a node of the book, on disk first. -> False: the node is not in the book any more.
        held: [the salt of the key that the machine there just proved], which settles who the node is."""
        with self.lock:
            n = self.nodes.get(host)
            if n is None:
                return False
            if held and (n.get("trust"), n.get("salt")) != ("proved", held[0]):
                n.update(settled(n, held[0], "proved"))
            n["pending"] = [salt, *(n.get("pending") or [])]
            self._save()
        return True

    def _refused(self, host, salt):
        """The machine there clearly did not take it: no node holds that key."""
        with self.lock:
            n = self.nodes.get(host)
            if n and salt in (n.get("pending") or []):
                n["pending"].remove(salt)
                self._save()

    def _has(self, host, salt, trust):
        """The machine there has proved the key of `salt`."""
        with self.lock:
            n = self.nodes.get(host)
            if n is None:
                return False
            n.update(settled(n, salt, trust))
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
            if code == 200 and isinstance(st, dict) and st.get("mode") == "satellite" and st.get("host") and isinstance(st["host"], str):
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

    def pair(self, url, hub_name, registry, hub_url, code=None, salt=None, held=()):
        """PUT the pairing (registry, hub, the node's own key; the pairing code when given) on the node. -> (paired, error, refused).
        refused: it said no to this key, so it does not hold it. Without an answer that is not known.
        `held`: [the salt of the key the node holds now], which goes in Authorization (none: the one it gets), so it accepts a re-pair without
        the code."""
        if not salt:
            raise ValueError("a node gets a key of its own, never the house key")
        key = auth.node_key(salt)
        body = {"registry": registry, "hub": hub_url, "hub_name": hub_name, "key": key}
        if code:
            body["code"] = code
        try:
            status, r = http("PUT", f"{url}/api/dsp/pair", body, timeout=5, token=auth.node_key(held[0]) if held else key, slack=2)
            if status == 200 and bool((r or {}).get("ok")):
                return True, None, False
            return False, (r or {}).get("error") if isinstance(r, dict) else f"HTTP {status}", False
        except urllib.error.HTTPError as e:
            # (409: it could not write it down, a full disk perhaps. It still proves the key it had)
            return False, http_error(e), e.code in (400, 401, 403) or e.code == 409 and bool(held) and bool(proves(url, held))
        except Exception as e:
            return False, f"{type(e).__name__}: {str(e)[:80]}", False

    def add(self, addr, hub_name, registry, hub_url, hub_addrs=(), code=None, alive=None, expect=None):
        """`alive(host)`: does the machine the book has under that name answer? Then another one cannot take the name.
        `expect`: only if the machine there has this name."""
        url, st = self.probe(addr, hub_name, hub_addrs)
        if expect and st["host"] != expect:
            raise NodeError(f"another machine answers at {url}: {st['host'][:60]}")
        with KEYS:
            return self._add(url, st, hub_name, registry, hub_url, code, alive)

    def _add(self, url, st, hub_name, registry, hub_url, code, alive):
        host = st["host"]
        with self.lock:
            was = self.nodes.get(host)
        if was and alive and was["url"].rstrip("/") != url and not same_address(was["url"], url):
            self._taken(was, url, alive)
        # a key of its own: the one it holds, if it proves that it does, else a new one (which the node takes with its
        # code, or from the hub it was paired with before nodes had keys). The name alone proves nothing.
        got = proves(url, known_salts(was)) if was and not code else None
        if was and was.get("trust") and not got and not code:
            raise NodeError(f"{st.get('label') or host}: this machine cannot prove that it is the {host} this hub knows: give its pairing "
                            "code (install.sh --pairing-code shows it on that machine)")
        at, salt = got or (url, None)
        held, new = [salt] if got else [], not salt
        trust = trust_in(was, salt) if got else "proved" if code or not was else "claimed"
        salt = salt or auth.new_salt()
        if was and new:
            self._pend(host, salt, held)
        paired, pair_error, refused = self.pair(at, hub_name, registry, hub_url, code, salt, held)
        if was and new and refused:
            self._refused(host, salt)
        if not paired and st.get("auth") is not None:
            # a node of 0.14 or later refused: unpaired, it would only ever show up, never run anything
            raise NodeError(f"{st.get('label') or host}: {pair_error}")
        if pair_error and ("404" in str(pair_error) or "not found" in str(pair_error)):
            pair_error = f"owl-node {st.get('version')} there cannot be paired yet (update it); it keeps the registry of its own node.yaml"
        sure = paired and bool(proves_key(at, salt))
        with self.lock:
            n = self.nodes.get(host) or {}
            if sure:
                keys = settled(n, salt, trust)
            elif n:                                     # what the book knew stays: the key is one that the node may hold
                keys = {x: n.get(x) for x in ("salt", "trust", "before")}
                keys["pending"] = [x for x in dict.fromkeys([salt, *(n.get("pending") or [])]) if x != n.get("salt")]
            else:
                keys = {"salt": salt}
            self.nodes[host] = dict({"host": host, "url": url, "label": st.get("label") or host, "added_at": time.time()}, **keys)
            self.removed.discard(host)
            self._save()
        return {"ok": True, "host": host, "url": url, "label": st.get("label") or host, "version": st.get("version"),
                "paired": paired, "pair_error": pair_error, "roles": st.get("roles")}

    def _taken(self, was, url, alive):
        """NodeError when the node `was` is where the book says, and the machine at `url` is another one of that name."""
        there, here = claim(was["url"], was), claim(url, was) or (0, {}, [])
        if there is None:                               # no answer just now: what the last poll says
            taken = alive(was["host"])
        elif there[0]:                                  # one that shows less than this one only took its address
            # its cable and its Wi-Fi: the same key as well, for anyone can read and repeat a node's `run`
            one = here[2] == there[2] and here[1].get("run") and here[1]["run"] == there[1].get("run")
            taken = here[0] <= there[0] and not one
        else:                                           # (a node from before keys can show nothing)
            taken = here[0] < 2 and alive(was["host"])
        if not taken:
            return
        now = (there or (0, {}))[1].get("host")
        if there and there[0] and isinstance(now, str) and now != was["host"]:
            raise NodeError(f"the machine this hub knows as {was['host']} is called {now[:60]} now ({was['url']}): remove {was['host']} in the "
                            f"designer and add {now[:60]} by that address, then add this one")
        raise NodeError(f"another machine is called {was['host']} already ({was['url']}): give this one a name of its own "
                        f"(install.sh --name). If it is the same machine, remove {was['host']} in the designer first")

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
                http("DELETE", f"{at}/api/dsp/pair", timeout=3, slack=2, token=None if salt == "" else auth.node_key(salt))
            except Exception:
                pass
        return {"ok": True, "host": host, "was_added": bool(n)}

    def ensure_keys(self, sats, hub_name, log=print):
        """A key of its own for every node of this book that has none yet: paired before 0.14 ('legacy', it accepts a re-pair
        from this hub's address), or added before nodes had their own, when they were given the house key. Their registry and
        hub stay what they are. A node that holds another key (a hub reinstalled without its backup) needs its pairing code:
        the designer says so (_nodes, key_ok). -> True: one said it took a key but did not prove it yet, ask again soon."""
        soon = False
        for e in self.entries():
            c, left = sats.get(e["host"]), self.unproved.pop(e["host"], 0)
            if left > 1:
                self.unproved[e["host"]] = left - 1
            if c is None or not c.ok:                                       # (busy still: it has not answered the poll either)
                soon = soon or left > 1
                continue
            kid = (c.status or {}).get("key_id") if (c.status or {}).get("auth") == "key" else None
            if kid is None and ((c.status or {}).get("auth") != "legacy" or e.get("trust")):
                continue                                                    # (paired before keys: no node that had proved one can be)
            if kid and e.get("salt") and e.get("trust") and kid == auth.key_id(auth.node_key(e["salt"])):
                continue                                                    # nothing to do, as nearly always
            try:
                with KEYS, c.handover:                                      # (calls to this node wait meanwhile)
                    if self._ensure_key(e["host"], c, c.status, kid, hub_name, log):
                        self.unproved[e["host"]] = 10
                soon = soon or e["host"] in self.unproved
            except Exception as err:                                        # one odd machine must not stop it for the others
                log(f"dsp: node {e['host']}: its key: {type(err).__name__}: {err}")
        return soon

    def _ensure_key(self, host, c, st, kid, hub_name, log):
        with self.lock:
            e = dict(self.nodes.get(host) or {})
        if not e or not kid and e.get("trust"):
            return

        def done(salt, trust):
            self.unproved.pop(host, None)
            if self._has(host, salt, trust):
                if c.salt != salt:
                    log(f"dsp: node {host}: has a key of its own now ({auth.key_id(auth.node_key(salt))})")
                c.salt, c.sure = salt, True
        if kid and kid in [auth.key_id(auth.node_key(x)) for x in known_salts(e) if x]:     # (one sent earlier arrived after all)
            got = proves(e["url"], [x for x in known_salts(e) if x])
            return done(got[1], trust_in(e, got[1])) if got else None
        rec, at, held = st.get("paired") or {}, e["url"], []
        if not rec.get("registry"):
            return
        if kid:                                         # the house key is this hub's, whatever the hub was called then
            if e.get("salt") and e.get("trust") == "proved":
                return
            at = proves_key(e["url"]) if kid == auth.key_id(auth.house_key()) else None
            if not at:
                return
            held = [None]
        elif rec.get("hub_name") not in (None, hub_name):
            return
        if len(e.get("pending") or []) >= MAX_OFFERS and (not held or e.get("trust") == "proved"):     # (else they went to others)
            if host not in self.told:
                self.told.add(host)
                log(f"dsp: node {host}: takes no key: add it again with its pairing code")
            return
        salt = auth.new_salt()
        if not self._pend(host, salt, held):
            return
        ok, err, refused = self.pair(at, hub_name, rec["registry"], rec.get("hub"), salt=salt, held=held)
        if proves_key(at, salt):                        # (also when the answer got lost)
            return done(salt, "proved" if held else "claimed")
        if refused:
            self._refused(host, salt)
        log(f"dsp: node {host}: " + ("took its key, but did not prove it yet" if ok else f"did not take its key{': ' + str(err) if err else ''}"))
        return ok
