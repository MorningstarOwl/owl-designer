"""Who may drive a node's dsp role (roadmap phase 1a, docs/improvement-plan.md).

The hub holds a **house key** (STATE_DIR/house-key, made on first use). Each node gets a **key of its own**, derived from
the house key and a random salt the hub keeps with the node (nodes.py), so a node cannot act as the hub towards another.
Nodes added before that hold the house key itself (no salt): the
hub gives them a key of their own as soon as they prove they hold it (nodes.ensure_keys). A node is paired once with its **pairing
code** (STATE_DIR/pairing-code, made by install.sh or on the dsp role's first start, and shown by install.sh; join.py
hands it over for the household), and from then on accepts its share, live controls, the injector and the hub backup only
with its key (Authorization: Bearer <key>).

  hub.json on the node   {registry, hub, hub_name, paired_at, key}   (`key` absent: paired before 1a)
  paired before 1a       the node accepts calls from its hub's address only (the address in hub.json), until that hub,
                         upgraded, re-pairs it with the key from the same address
  re-pairing             with the key the node holds (the same hub, e.g. a new registry URL), or with its pairing code
                         (another hub, or a hub restored without the key)

Every path is resolved at call time: tests point config.STATE_DIR elsewhere."""
import base64, hashlib, hmac, ipaddress, os, re, secrets, socket, threading
from urllib.parse import urlsplit

from .. import config
from ..config import atomic_write, read_json

CODE_ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ"      # no 0/O, 1/I: read off a terminal, typed into a phone
KEY_RE = re.compile(r"^[A-Za-z0-9_-]{32,128}$")
KEY_DIR = "/etc/owl-node"       # the keys the household puts on the hub by hand (phone.key, phone-announce.token)


def key_file(value, suffix):
    """The path of a key a design names, or ValueError. A design comes in over an API without a login, and what is in the
    file is used as a key or sent to an address from the same design: so a name that ends in `suffix`, in KEY_DIR, and
    nothing else (not /proc/self/environ, not the house key, not a link out of the folder)."""
    d, name = os.path.split(str(value or "").strip())
    if d not in ("", KEY_DIR) or not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._-]{0,80}", name) or not name.endswith(suffix):
        raise ValueError(f"a key file is a name ending in {suffix} in {KEY_DIR}")
    p = os.path.join(KEY_DIR, name)
    if os.path.realpath(p) != os.path.join(os.path.realpath(KEY_DIR), name):
        raise ValueError(f"{p} is a link to somewhere else")
    return p


def _path(name):
    return os.path.join(config.STATE_DIR, name)


def _read(path):
    try:
        with open(path) as f:
            return f.read().strip()
    except OSError:
        return None


# ---------------------------------------------------------------------------------------------- hub: the house key
_making = threading.Lock()          # two threads must not each make one


def _secret(name, create=True):
    k = _read(_path(name))
    if k and KEY_RE.match(k) or not create:
        return k if k and KEY_RE.match(k) else None
    with _making:
        k = _read(_path(name))
        if not k or not KEY_RE.match(k):
            k = secrets.token_urlsafe(32)
            atomic_write(_path(name), k)
    return k


def house_key(create=True):
    """The hub's house key (made on first use), or None."""
    return _secret("house-key", create)


def set_house_key(key):
    """A restored hub takes over its predecessor's key, so its nodes keep accepting it."""
    if not isinstance(key, str) or not KEY_RE.match(key):
        raise ValueError("not a house key")
    atomic_write(_path("house-key"), key)


def node_secret():
    """Hub: what the nodes' own keys are made from. Never on any other machine, unlike the house key, which every node
    added before 0.15 was given: such a node, or its old memory card, cannot work out another's key."""
    return _secret("node-secret")


def new_salt():
    return "s2-" + secrets.token_hex(16)


def node_key(salt=None):
    """Hub: the key of the node with this salt; without one (added before nodes had their own) the house key, which goes
    only to a machine that proved it holds it (nodes.proves_key). Nothing but the salt is stored, so a hub restored with
    its secrets knows every node's key. (A salt without "s2-" is from before node_secret: made from the house key.)"""
    if not salt:
        return house_key()
    k = node_secret() if salt.startswith("s2-") else house_key()
    d = hmac.new(k.encode(), f"owl-node key|{salt}".encode(), hashlib.sha256).digest()
    return base64.urlsafe_b64encode(d).decode().rstrip("=")


def key_id(key):
    """A short fingerprint of a key: shows which key a node holds without revealing it."""
    return hashlib.sha256(key.encode()).hexdigest()[:10] if key else None


# --------------------------------------------------------------------------------------------- node: pairing code
def norm_code(code):
    return re.sub(r"[^A-Z0-9]", "", str(code or "").upper())


def pairing_code(create=True):
    """This node's pairing code, XXXX-XXXX (made on first use), or None."""
    c = norm_code(_read(_path("pairing-code")))
    if len(c) == 8 and all(ch in CODE_ALPHABET for ch in c):
        return f"{c[:4]}-{c[4:]}"
    if not create:
        return None
    c = "".join(secrets.choice(CODE_ALPHABET) for _ in range(8))
    atomic_write(_path("pairing-code"), f"{c[:4]}-{c[4:]}\n")
    return f"{c[:4]}-{c[4:]}"


def code_ok(given):
    mine, got = norm_code(pairing_code()), norm_code(given)
    return bool(got) and hmac.compare_digest(got, mine)


# ----------------------------------------------------------------------------------------- node: the pairing record
def pairing():
    """The node's pairing record (hub.json), or None."""
    rec = read_json(config.HUB_FILE, None)
    return rec if isinstance(rec, dict) else None


def public_pairing(rec=None):
    """The pairing record without its key, for status answers."""
    rec = pairing() if rec is None else rec
    return {k: v for k, v in rec.items() if k != "key"} if rec else None


def state(rec=None):
    """'unpaired', 'legacy' (paired before 1a: no key) or 'key'."""
    rec = pairing() if rec is None else rec
    return "unpaired" if not rec else "key" if rec.get("key") else "legacy"


def bearer(headers):
    v = (headers.get("Authorization") or "").strip()
    return v[7:].strip() if v[:7].lower() == "bearer " else None


def _resolve(host):
    try:
        return {ipaddress.ip_address(host)}
    except ValueError:
        pass
    try:
        return {ipaddress.ip_address(a[4][0]) for a in socket.getaddrinfo(host, None)}
    except OSError:
        return set()


def from_hub(peer, rec):
    """Does a request from address `peer` come from the hub of this (pre-1a) pairing record? Its hub and registry
    URLs name the hub machine."""
    if not rec:
        return False
    try:
        ip = ipaddress.ip_address(peer)
    except ValueError:
        return False
    hosts = {urlsplit(rec.get(k) or "").hostname for k in ("hub", "registry")} - {None, ""}
    return any(ip in _resolve(h) for h in hosts)


def authorized(handler):
    """May this request use the node's protected endpoints? The house key; paired before 1a: the hub's address."""
    rec = pairing()
    if not rec:
        return False
    if rec.get("key"):
        got = bearer(handler.headers)
        return bool(got) and hmac.compare_digest(got, rec["key"])
    return from_hub(handler.client_address[0], rec)


def may_pair(handler, body):
    """-> None when this pairing request may replace the record, else why not."""
    rec = pairing()
    if body.get("code") is not None and code_ok(body.get("code")):
        return None
    if rec and rec.get("key"):
        got = bearer(handler.headers)
        if got and hmac.compare_digest(got, rec["key"]):
            return None
        return ("this node is paired with a hub already: pair it again with its pairing code "
                "(install.sh --pairing-code shows it on that machine)")
    if rec and from_hub(handler.client_address[0], rec):
        return None                            # the hub it was paired with before 1a, now handing over its key
    if body.get("code") is not None:
        return "wrong pairing code"
    return "pairing code required: install.sh --pairing-code shows it on that machine"


# ------------------------------------------------------------------------------- a node that moved to a new address
# The registry says where a node is now, but anything can register there: before the hub points a node of its book at
# a new address (and sends its house key there), the machine at that address proves it holds the key without showing
# it. The hub sends a fresh nonce (GET /api/dsp/status?challenge=<nonce>); the node answers HMAC(key, nonce + the
# address the request reached it on). That address binds the proof: a machine that relays the challenge to the real
# node gets a proof for the real node's address, not for its own.
NONCE_RE = re.compile(r"[0-9a-f]{32,64}")
MOVE_CONTEXT = "owl-node moved"


def norm_ip(addr):
    """'::ffff:192.0.2.20' -> '192.0.2.20'; anything else as it is."""
    try:
        ip = ipaddress.ip_address(str(addr).strip("[]"))
    except ValueError:
        return str(addr)
    return str(ip.ipv4_mapped) if getattr(ip, "ipv4_mapped", None) else str(ip)


def move_proof(key, nonce, addr):
    return hmac.new(key.encode(), f"{MOVE_CONTEXT}|{nonce}|{norm_ip(addr)}".encode(), hashlib.sha256).hexdigest()


def node_move_proof(nonce, local_addr, rec=None):
    """The node's answer to a hub's challenge: None when it holds no key or the nonce is not one."""
    rec = pairing() if rec is None else rec
    if not rec or not rec.get("key") or not isinstance(nonce, str) or not NONCE_RE.fullmatch(nonce):
        return None
    return move_proof(rec["key"], nonce, local_addr)


def move_proof_ok(nonce, addr, proof, salt=None):
    """Hub: does `proof` show that the node reached at `addr` holds the key this hub gave it (node_key)?"""
    if not house_key(create=False) or not isinstance(proof, str) or not re.fullmatch(r"[0-9a-f]{64}", proof):
        return False
    key = node_key(salt)
    return hmac.compare_digest(proof, move_proof(key, nonce, addr))


def tighten():
    """Make the secret-bearing state files written before 1a owner-only (atomic_write is 0600 from 1a on)."""
    for name in ("hub.json", "hub-backup.json", "mqtt.json", "dsp-design.json", "dsp-design.prev.json", "dsp-draft.json",
                 "house-key", "pairing-code"):
        p = _path(name)
        try:
            if os.stat(p).st_mode & 0o077:
                os.chmod(p, 0o600)
        except OSError:
            pass
    hist = _path("dsp-history")
    try:
        for f in os.listdir(hist):
            os.chmod(os.path.join(hist, f), 0o600)
    except OSError:
        pass
