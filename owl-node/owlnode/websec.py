"""The request guard every owl-node HTTP server runs before a handler sees the request (controller, the dsp engine on
the hub and on nodes, the node agent, Stream out).

What it stops: a web page someone in the house opens acting on these APIs (a cross-site form or fetch, a cross-site
WebSocket, DNS rebinding), and requests too large to hold. What it does not stop: a device on the LAN talking to the
APIs directly. Node calls are authenticated with the house key (dsp/auth.py); a login for the designer is roadmap
phase 1b (docs/improvement-plan.md).

  Host      must name this machine in a way no public web page can borrow: an IP literal, a single-label name, a
            private suffix (.local .lan .home .home.arpa .internal .localdomain .localhost), this machine's own
            names, or a name in OWL_ALLOWED_HOSTS (comma-separated: a reverse proxy's or Tailscale's name). DNS
            rebinding always arrives with the attacker's public name in Host.
  writes    POST/PUT/PATCH/DELETE and WebSocket upgrades sent by a browser must be same-origin: Origin, when sent,
            must match Host (or X-Forwarded-Host, which no cross-site request can set) or be in OWL_ALLOWED_ORIGINS,
            and Sec-Fetch-Site must not say cross-site. Other clients (curl, Home Assistant's rest_command, the hub
            calling its nodes) send neither header and pass.
  ingress   Home Assistant's ingress proxy (X-Ingress-Path from OWL_INGRESS_PEER, default 172.30.32.2) is trusted
            where the server allows it (the add-on): HA has signed the user in, and Host and Origin are HA's own.
"""
import ipaddress, json, os, socket
from urllib.parse import urlsplit

PRIVATE_SUFFIXES = (".local", ".lan", ".home", ".home.arpa", ".internal", ".localdomain", ".localhost")
UNSAFE = frozenset(("POST", "PUT", "PATCH", "DELETE"))
MAX_BODY = 8 * 2**20                  # a design is ~15 KB, a hub backup ~60 KB: 8 MB is far above any honest request
_own = None


class BodyError(Exception):
    """A request body that cannot be accepted: `code` is the HTTP status to answer with."""

    def __init__(self, code, msg):
        super().__init__(msg)
        self.code = code


def _env_set(name):
    return {v.strip().lower().rstrip(".") for v in os.environ.get(name, "").split(",") if v.strip()}


def own_names():
    """This machine's own host names (short and fully qualified), lower-case."""
    global _own
    if _own is None:
        names = {"localhost"}
        for f in (socket.gethostname, socket.getfqdn):
            try:
                n = (f() or "").lower().rstrip(".")
            except OSError:
                continue
            if n:
                names.update((n, n.split(".")[0]))
        _own = names
    return _own


def host_name(value):
    """A Host header value -> the lower-case name without its port (an IPv6 literal without its brackets)."""
    v = (value or "").strip().lower()
    if v.startswith("["):
        end = v.find("]")
        return v[1:end] if end > 0 else v[1:]
    if v.count(":") == 1:
        v = v.split(":", 1)[0]
    return v.rstrip(".")


def host_ok(value):
    """May a request that says Host: <value> be answered? (See the module docstring.)"""
    h = host_name(value)
    if not h:
        return True                   # HTTP/1.0 without Host: not a browser
    try:
        ipaddress.ip_address(h)
        return True
    except ValueError:
        pass
    if "." not in h or h.endswith(PRIVATE_SUFFIXES):
        return True
    return h in own_names() or h in _env_set("OWL_ALLOWED_HOSTS")


def _netloc(value, scheme):
    """host[:port] with the scheme's default port dropped, lower-case."""
    v = (value or "").strip().lower()
    for suffix in ((":80",) if scheme == "http" else (":443",) if scheme == "https" else ()):
        if v.endswith(suffix):
            v = v[: -len(suffix)]
    return v


def same_origin(headers):
    """Is this request, if a browser sent it, from a page of this server? (Non-browser clients pass.)"""
    origin = (headers.get("Origin") or "").strip()
    if origin:
        if origin.lower() == "null":
            return False
        if origin.lower().rstrip("/") in _env_set("OWL_ALLOWED_ORIGINS"):
            return True
        u = urlsplit(origin)
        if not u.netloc:
            return False
        mine = _netloc(u.netloc, u.scheme)
        return any(mine == _netloc(headers.get(k), u.scheme) for k in ("Host", "X-Forwarded-Host") if headers.get(k))
    return (headers.get("Sec-Fetch-Site") or "").strip().lower() in ("", "same-origin", "none")


def ingress(handler):
    """A request through Home Assistant's ingress proxy (only meaningful where the server runs as the add-on)."""
    peer = (handler.client_address or ("",))[0]
    return bool(handler.headers.get("X-Ingress-Path")) and peer == os.environ.get("OWL_INGRESS_PEER", "172.30.32.2")


def refuse(handler, trust_ingress=False):
    """-> None when the request may proceed, else (HTTP status, message)."""
    if trust_ingress and ingress(handler):
        return None
    host = handler.headers.get("Host")
    if not host_ok(host):
        return 403, (f"host {host_name(host)!r} is not allowed here (DNS rebinding protection): open this machine by its "
                     "address or local name, or add the name to OWL_ALLOWED_HOSTS")
    upgrade = "websocket" in (handler.headers.get("Upgrade") or "").lower()
    if (handler.command in UNSAFE or upgrade) and not same_origin(handler.headers) and not handler.origin_allowed(handler.headers.get("Origin") or ""):
        return 403, "cross-site request refused: open the designer from this machine's own address"
    return None


def read_body(handler, limit=MAX_BODY):
    """The request body, at most `limit` bytes (BodyError 413 beyond; the connection is then closed unread)."""
    if handler.headers.get("Transfer-Encoding"):
        handler.close_connection = True
        raise BodyError(411, "send the body with a Content-Length")
    try:
        n = int(handler.headers.get("Content-Length") or 0)
    except ValueError:
        handler.close_connection = True
        raise BodyError(400, "bad Content-Length")
    if n < 0:
        handler.close_connection = True
        raise BodyError(400, "bad Content-Length")
    if n > limit:
        handler.close_connection = True
        raise BodyError(413, f"request body over {limit // 2**20} MB")
    return handler.rfile.read(n) if n else b""


def read_json(handler, limit=MAX_BODY):
    """The request body as JSON ({} when empty). BodyError 400 when it is not JSON."""
    raw = read_body(handler, limit)
    try:
        return json.loads(raw or b"{}")
    except ValueError:
        raise BodyError(400, "the body is not JSON")


class Guard:
    """Mixin for BaseHTTPRequestHandler subclasses (first in the bases): every request passes refuse() before its do_*
    method runs, whatever the method."""
    trust_ingress = False

    def origin_allowed(self, origin):
        """A page from elsewhere this server takes writes from after all."""
        return False

    def parse_request(self):
        if not super().parse_request():
            return False
        why = refuse(self, trust_ingress=self.trust_ingress)
        if why is None:
            return True
        code, msg = why
        data = json.dumps({"ok": False, "error": msg}).encode()
        self.close_connection = True
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(data)
        return False
