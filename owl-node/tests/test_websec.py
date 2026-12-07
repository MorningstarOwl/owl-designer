"""websec: the request guard of every owl-node HTTP server. A web page someone in the house opens must not reach the
APIs (cross-site writes, cross-site WebSockets, DNS rebinding), while the designer itself, Home Assistant's
rest_command, curl and the hub's own calls keep working; and no request is read whatever its announced size."""
import io, json, os, socket, sys, threading, unittest, urllib.error, urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from unittest import mock

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
from owlnode import websec  # noqa: E402


class Hosts(unittest.TestCase):
    def test_addresses_and_local_names_pass(self):
        for h in ("192.0.2.10", "192.0.2.10:8361", "[fe80::1]:8361", "::1", "owlhub", "owlhub:8361", "owlhub.local",
                  "box.lan:8361", "hub.home.arpa", "hub.internal", "localhost:8362", "x.localhost", "", None):
            self.assertTrue(websec.host_ok(h), h)

    def test_public_names_are_dns_rebinding(self):
        for h in ("evil.example.com", "attacker.com:8361", "192-0-2-10.nip.io", "owl.tailnet.ts.net"):
            self.assertFalse(websec.host_ok(h), h)

    def test_allowed_hosts_and_own_names(self):
        with mock.patch.dict(os.environ, {"OWL_ALLOWED_HOSTS": "owl.tailnet.ts.net, Audio.Example.org"}):
            self.assertTrue(websec.host_ok("owl.tailnet.ts.net:8361"))
            self.assertTrue(websec.host_ok("audio.example.org"))
            self.assertFalse(websec.host_ok("evil.example.org"))
        with mock.patch.object(websec, "_own", {"localhost", "hub.example.net", "hub"}):
            self.assertTrue(websec.host_ok("hub.example.net:8361"))


class Origins(unittest.TestCase):
    def test_same_origin(self):
        self.assertTrue(websec.same_origin({"Host": "192.0.2.10:8361", "Origin": "http://192.0.2.10:8361"}))
        self.assertTrue(websec.same_origin({"Host": "owlhub.local", "Origin": "http://owlhub.local:80"}))
        self.assertTrue(websec.same_origin({"Host": "127.0.0.1:8362", "X-Forwarded-Host": "owl.example.org",
                                            "Origin": "https://owl.example.org"}))

    def test_cross_site(self):
        self.assertFalse(websec.same_origin({"Host": "192.0.2.10:8361", "Origin": "http://evil.example.com"}))
        self.assertFalse(websec.same_origin({"Host": "192.0.2.10:8361", "Origin": "http://192.0.2.10:8362"}))  # other port
        self.assertFalse(websec.same_origin({"Host": "192.0.2.10:8361", "Origin": "null"}))
        self.assertFalse(websec.same_origin({"Host": "192.0.2.10:8361", "Sec-Fetch-Site": "cross-site"}))

    def test_clients_that_are_not_browsers_pass(self):
        self.assertTrue(websec.same_origin({"Host": "192.0.2.10:8362"}))
        self.assertTrue(websec.same_origin({"Host": "192.0.2.10:8362", "Sec-Fetch-Site": "same-origin"}))

    def test_allowed_origins(self):
        with mock.patch.dict(os.environ, {"OWL_ALLOWED_ORIGINS": "https://dash.example.org"}):
            self.assertTrue(websec.same_origin({"Host": "192.0.2.10:8361", "Origin": "https://dash.example.org"}))


class Bodies(unittest.TestCase):
    def handler(self, headers, body=b""):
        return mock.Mock(headers=headers, rfile=io.BytesIO(body), close_connection=False)

    def test_limits(self):
        h = self.handler({"Content-Length": str(10 * 2**20)})
        with self.assertRaises(websec.BodyError) as e:
            websec.read_body(h)
        self.assertEqual(e.exception.code, 413)
        self.assertTrue(h.close_connection)
        self.assertEqual(h.rfile.tell(), 0)                      # nothing was read
        for headers, code in (({"Content-Length": "x"}, 400), ({"Content-Length": "-5"}, 400), ({"Transfer-Encoding": "chunked"}, 411)):
            with self.assertRaises(websec.BodyError) as e:
                websec.read_body(self.handler(headers))
            self.assertEqual(e.exception.code, code)

    def test_json(self):
        self.assertEqual(websec.read_json(self.handler({"Content-Length": "8"}, b'{"a": 1}')), {"a": 1})
        self.assertEqual(websec.read_json(self.handler({})), {})
        with self.assertRaises(websec.BodyError):
            websec.read_json(self.handler({"Content-Length": "3"}, b"x=1"))


class Echo(websec.Guard, BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, *a):
        pass

    def _ok(self):
        data = json.dumps({"ok": True, "method": self.command}).encode()
        self.send_response(200)
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def do_GET(self):
        self._ok()

    def do_POST(self):
        websec.read_body(self)
        self._ok()


class Guarded(unittest.TestCase):
    def setUp(self):
        self.srv = ThreadingHTTPServer(("127.0.0.1", 0), Echo)
        threading.Thread(target=self.srv.serve_forever, daemon=True).start()
        self.base = f"http://127.0.0.1:{self.srv.server_address[1]}"

    def tearDown(self):
        self.srv.shutdown()
        self.srv.server_close()

    def call(self, method, headers=None, body=None):
        req = urllib.request.Request(self.base + "/x", method=method, data=body, headers=headers or {})
        try:
            with urllib.request.urlopen(req, timeout=5) as r:
                return r.status
        except urllib.error.HTTPError as e:
            return e.code

    def test_designer_curl_and_hub_calls_pass(self):
        self.assertEqual(self.call("GET"), 200)
        self.assertEqual(self.call("POST", body=b"{}"), 200)
        self.assertEqual(self.call("POST", {"Origin": self.base}, b"{}"), 200)

    def test_cross_site_and_rebinding_refused(self):
        self.assertEqual(self.call("POST", {"Origin": "http://evil.example.com", "Content-Type": "text/plain"}, b"{}"), 403)
        self.assertEqual(self.call("GET", {"Host": "evil.example.com"}), 403)
        self.assertEqual(self.call("GET", {"Upgrade": "websocket", "Connection": "Upgrade", "Origin": "http://evil.example.com"}), 403)
        self.assertEqual(self.call("GET", {"Origin": "http://evil.example.com"}), 200)     # a plain cross-site GET reads nothing


class ControllerTunnel(unittest.TestCase):
    """The controller checks the browser's Origin, then hands the WebSocket upgrade to the dsp role with the dsp role's
    own address in Host and no Origin, so the dsp role's guard (which sees a proxied request) lets it through."""

    def test_rewrites_host_and_drops_origin(self):
        from owlnode import controller
        up = socket.socket()
        up.bind(("127.0.0.1", 0))
        up.listen(1)
        got = {}

        def upstream():
            c, _ = up.accept()
            got["head"] = c.recv(65536).decode()
            c.close()
        threading.Thread(target=upstream, daemon=True).start()
        dsp = f"http://127.0.0.1:{up.getsockname()[1]}"
        srv = ThreadingHTTPServer(("127.0.0.1", 0), controller.Handler)
        threading.Thread(target=srv.serve_forever, daemon=True).start()
        port = srv.server_address[1]
        try:
            with mock.patch.object(controller, "DSP_API", dsp):
                s = socket.create_connection(("127.0.0.1", port), timeout=5)
                s.sendall((f"GET /api/dsp/ws HTTP/1.1\r\nHost: 127.0.0.1:{port}\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                           f"Origin: http://127.0.0.1:{port}\r\nSec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\n"
                           "Sec-WebSocket-Version: 13\r\n\r\n").encode())
                s.settimeout(5)
                try:
                    s.recv(100)
                except OSError:
                    pass
                s.close()
            for _ in range(50):
                if "head" in got:
                    break
                threading.Event().wait(0.05)
            head = got["head"].lower()
            self.assertIn(f"host: 127.0.0.1:{up.getsockname()[1]}\r\n", head)
            self.assertIn(f"x-forwarded-host: 127.0.0.1:{port}\r\n", head)
            self.assertNotIn("origin:", head)
            self.assertIn("sec-websocket-key:", head)
        finally:
            srv.shutdown()
            srv.server_close()
            up.close()

    def test_cross_site_upgrade_never_reaches_the_dsp_role(self):
        from owlnode import controller
        srv = ThreadingHTTPServer(("127.0.0.1", 0), controller.Handler)
        threading.Thread(target=srv.serve_forever, daemon=True).start()
        port = srv.server_address[1]
        try:
            with mock.patch.object(controller, "DSP_API", "http://127.0.0.1:9"):
                s = socket.create_connection(("127.0.0.1", port), timeout=5)
                s.sendall((f"GET /api/dsp/probe?block=aec1&port=out HTTP/1.1\r\nHost: 127.0.0.1:{port}\r\nUpgrade: websocket\r\n"
                           "Connection: Upgrade\r\nOrigin: http://evil.example.com\r\nSec-WebSocket-Key: x\r\n\r\n").encode())
                self.assertIn(b" 403 ", s.recv(200))
                s.close()
        finally:
            srv.shutdown()
            srv.server_close()


if __name__ == "__main__":
    unittest.main()
