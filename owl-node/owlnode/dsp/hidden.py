"""Camera links on their way out of the hub and back.

An RTSP link carries the camera's password (UniFi Protect: the path is an access token), and the hub's API has no login.
So a design that leaves the hub has a stand-in where a block type marks a parameter `secret`: `rtsp://<camera>:554/#hidden:<code>`.
The designer works with it like with any value: it can be moved, copied to another block, compared, saved and deployed, and
here it becomes the link again. The code is an HMAC of the link under the house key, so it says nothing about the link,
and the same link always has the same one (the canvas compares designs by it). Only the hub's own files, and the backup
its nodes keep for a new hub, hold the link itself.

A stand-in is turned back in `secret` parameters only. Anywhere else (a label, another block's address) it would come back out.
"""
import collections, hashlib, hmac, re, threading

from . import auth

STAND_IN = re.compile(r"#hidden:([0-9a-f]{32})$")
KEEP = 500                  # links typed but never deployed are remembered only until the engine restarts


def address(url):
    """scheme://host:port of a link, or "" when it cannot be told apart from the credentials (a password with a / in it)."""
    m = re.match(r"^([a-z][a-z0-9+.-]*)://([^/?#\s]*)(.*)$", str(url or ""), re.S | re.I)
    if not m:
        return ""
    scheme, where, rest = m.groups()
    if "@" in rest:
        return ""
    where = where.rsplit("@", 1)[-1]
    return f"{scheme}://{where}" if re.fullmatch(r"([A-Za-z0-9._-]+|\[[0-9A-Fa-f:.]+\])(:\d{1,5})?", where) else ""


def scrub(text, *links):
    """A message somebody else wrote (MediaMTX, GStreamer), without the links it may quote."""
    text = str(text)
    for u in sorted({u for u in links if u}, key=len, reverse=True):
        text = text.replace(u, f"{address(u) or '(link)'}/...")
    return re.sub(r"\brtsps?://[^\s\"'<>]*@[^\s\"'<>]*", lambda m: f"{address(m[0]) or '(link)'}/...", text)


def is_stand_in(value):
    return isinstance(value, str) and bool(STAND_IN.search(value))


class Links:
    """`saved()` gives the designs the hub has on disk: where a stand-in made before the engine started is looked up."""

    def __init__(self, types, saved=lambda: ()):
        self.types, self.saved = types, saved
        self.known = collections.OrderedDict()          # code -> link
        self.lock = threading.Lock()

    def _secret(self, block):
        """The names of a block's secret parameters that are set."""
        bt = self.types.get(block.get("type")) if isinstance(block, dict) else None
        p = block.get("params") if bt is not None else None
        return [k for k, s in bt.params.items() if s.get("secret") and isinstance(p.get(k), str) and p[k]] if isinstance(p, dict) else []

    def _each(self, design, change):
        """A copy of the design with change(value) in place of every secret; what it does not change is shared."""
        if not isinstance(design, dict) or not isinstance(design.get("blocks"), list):
            return design
        out = []
        for b in design["blocks"]:
            names = self._secret(b)
            out.append(dict(b, params=dict(b["params"], **{k: change(b["params"][k]) for k in names})) if names else b)
        return dict(design, blocks=out)

    def stand_in(self, link):
        if not link or is_stand_in(link):
            return link
        code = hmac.new(auth.house_key().encode(), b"camera link\0" + link.encode(), hashlib.sha256).hexdigest()[:32]
        with self.lock:
            self.known[code] = link
            self.known.move_to_end(code)
            while len(self.known) > KEEP:
                self.known.popitem(last=False)
        return f"{address(link) or 'rtsp://camera'}/#hidden:{code}"

    def hide(self, design):
        return self._each(design, self.stand_in)

    def link(self, value):
        """The link a stand-in is for. One this hub does not know (from another hub's export) stays as it is: the compiler says so."""
        m = STAND_IN.search(value) if isinstance(value, str) else None
        if not m:
            return value
        if m[1] not in self.known:
            for d in self.saved():
                self.hide(d)
        return self.known.get(m[1], value)

    def reveal(self, design):
        return self._each(design, self.link)

    def typed(self, design):
        """{block id: {parameter: stand-in}} of the links a design brought in full: the designer swaps them on its canvas."""
        out = {}
        for b in design.get("blocks") or [] if isinstance(design, dict) else []:
            new = {k: self.stand_in(b["params"][k]) for k in self._secret(b) if not is_stand_in(b["params"][k])}
            if new:
                out[b.get("id")] = new
        return out

    def param(self, block_type, name, value):
        """The value of one parameter on its way in."""
        bt = self.types.get(block_type)
        return self.link(value) if bt is not None and (bt.params.get(name) or {}).get("secret") else value

    def backup(self, bundle, change):
        """A hub backup with change (hide or reveal) done to its designs."""
        if not isinstance(bundle, dict) or not isinstance(bundle.get("data"), dict):
            return bundle
        return dict(bundle, data={k: change(v) if k in ("design", "prev", "draft") else v for k, v in bundle["data"].items()})
