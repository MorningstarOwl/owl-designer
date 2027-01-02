"""A node added by address that comes back at another one (DHCP, cable to Wi-Fi) is followed there by the hub, once the
machine at the new address proves it holds the house key (auth.py: HMAC over a fresh nonce and the address the request
reached, so the key never goes to an address the registry merely claims, and a relay cannot borrow the real node's
proof). Runs the real SatHandler against a stub executor (no PipeWire)."""
import json, os, sys, threading, time, unittest
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from types import SimpleNamespace
from unittest import mock

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
from _owltmp import isolate  # noqa: E402
from owlnode import config  # noqa: E402
from owlnode.config import atomic_write  # noqa: E402
from owlnode.dsp import auth  # noqa: E402
from owlnode.dsp import inventory as INV  # noqa: E402
from owlnode.dsp import nodes as NB  # noqa: E402
from owlnode.dsp.satellite import http  # noqa: E402

KEY = "k" * 43
OTHER = "o" * 43
NONCE = "ab" * 16


class Stub:
    def __init__(self):
        self.cfg = SimpleNamespace(name="kitchen", label="Kitchen", area="Kitchen", roles=["agent", "audio", "dsp"], registries=[])

    def status(self):
        return {"mode": "satellite", "host": self.cfg.name}


class Proof(unittest.TestCase):
    def setUp(self):
        isolate(self)
        os.makedirs(config.STATE_DIR, exist_ok=True)

    def test_proof_is_bound_to_key_nonce_and_address(self):
        rec = {"key": KEY}
        p = auth.node_move_proof(NONCE, "192.0.2.20", rec)
        self.assertEqual(p, auth.move_proof(KEY, NONCE, "::ffff:192.0.2.20"))
        auth.set_house_key(KEY)
        self.assertTrue(auth.move_proof_ok(NONCE, "192.0.2.20", p))
        self.assertFalse(auth.move_proof_ok(NONCE, "192.0.2.21", p))           # relayed: another address
        self.assertFalse(auth.move_proof_ok("cd" * 16, "192.0.2.20", p))       # an old answer
        auth.set_house_key(OTHER)
        self.assertFalse(auth.move_proof_ok(NONCE, "192.0.2.20", p))           # another hub's node

    def test_no_proof_without_a_key_or_a_real_nonce(self):
        self.assertIsNone(auth.node_move_proof(NONCE, "192.0.2.20", {}))
        self.assertIsNone(auth.node_move_proof(NONCE, "192.0.2.20", {"registry": "x"}))     # paired before 0.14
        for bad in ("", "short", "zz" * 16, NONCE + "\n"):
            self.assertIsNone(auth.node_move_proof(bad, "192.0.2.20", {"key": KEY}), bad)


class Follow(unittest.TestCase):
    def setUp(self):
        isolate(self)
        os.makedirs(config.STATE_DIR, exist_ok=True)
        from owlnode.dsp import server
        self.server = server
        self.saved = server.SatHandler.sd
        server.SatHandler.sd = Stub()
        atomic_write(config.HUB_FILE, {"registry": "http://192.0.2.10:8010", "hub": "http://192.0.2.10:8361",
                                       "hub_name": "livingroom", "key": KEY})
        auth.set_house_key(KEY)
        self.srv = ThreadingHTTPServer(("127.0.0.1", 0), server.SatHandler)
        threading.Thread(target=self.srv.serve_forever, daemon=True).start()
        self.url = f"http://127.0.0.1:{self.srv.server_address[1]}"
        p = mock.patch.object(NB, "NODES_FILE", os.path.join(config.STATE_DIR, "dsp-nodes.json"))
        p.start()
        self.addCleanup(p.stop)
        self.book = NB.NodeBook()
        self.book.nodes["kitchen"] = {"host": "kitchen", "url": "http://192.0.2.20:8362", "label": "Kitchen", "added_at": 0}
        self.inv = INV.Inventory(SimpleNamespace(name="livingroom", node_id="hub"), None)
        self.inv.book = self.book

    def tearDown(self):
        self.srv.shutdown()
        self.srv.server_close()
        self.server.SatHandler.sd = self.saved

    def test_status_answers_a_challenge(self):
        st = http("GET", f"{self.url}/api/dsp/status?challenge={NONCE}")[1]
        self.assertEqual(st["challenge"], NONCE)
        self.assertEqual(st["proof"], auth.move_proof(KEY, NONCE, "127.0.0.1"))
        self.assertNotIn(KEY, json.dumps(st))
        self.assertNotIn("proof", http("GET", f"{self.url}/api/dsp/status")[1])

    def test_follows_a_node_that_proves_itself(self):
        self.inv._try_follow("kitchen", "127.0.0.1", self.url, "http://192.0.2.20:8362")
        self.assertEqual(self.book.entries()[0]["url"], self.url)
        self.assertEqual(self.book.entries()[0]["moved_from"], "http://192.0.2.20:8362")
        self.assertEqual(json.load(open(NB.NODES_FILE))["nodes"][0]["url"], self.url)

    def test_not_another_hubs_node(self):
        auth.set_house_key(OTHER)
        self.inv._try_follow("kitchen", "127.0.0.1", self.url, "http://192.0.2.20:8362")
        self.assertEqual(self.book.entries()[0]["url"], "http://192.0.2.20:8362")

    def test_not_a_relay(self):
        # another machine passes the hub's question on to the real node: the proof names the address the node was asked at
        node = self.url

        class Relay(BaseHTTPRequestHandler):
            def log_message(self, *a):
                pass

            def do_GET(self):
                st = json.dumps(http("GET", node + self.path)[1]).encode()
                self.send_response(200)
                self.send_header("Content-Length", str(len(st)))
                self.end_headers()
                self.wfile.write(st)
        srv = ThreadingHTTPServer(("127.0.0.2", 0), Relay)
        threading.Thread(target=srv.serve_forever, daemon=True).start()
        self.addCleanup(srv.server_close)
        self.addCleanup(srv.shutdown)
        url = f"http://127.0.0.2:{srv.server_address[1]}"
        self.assertIn("proof", http("GET", f"{url}/api/dsp/status?challenge={NONCE}")[1])
        self.inv._try_follow("kitchen", "127.0.0.2", url, "http://192.0.2.20:8362")
        self.assertEqual(self.book.entries()[0]["url"], "http://192.0.2.20:8362")

    def test_not_a_node_of_another_name(self):
        self.server.SatHandler.sd.cfg.name = "garage"
        self.inv._try_follow("kitchen", "127.0.0.1", self.url, "http://192.0.2.20:8362")
        self.assertEqual(self.book.entries()[0]["url"], "http://192.0.2.20:8362")

    def test_when_to_try(self):
        tried = []
        self.inv._try_follow = lambda *a: tried.append(a)
        with mock.patch.object(INV.threading, "Thread", lambda target, args, **k: SimpleNamespace(start=lambda: target(*args))):
            old = "http://192.0.2.20:8362"
            now = time.time()
            self.inv._probes["kitchen"] = SimpleNamespace(ok=True, last_ok=now, started_at=now - 600)
            self.inv._follow_moved("kitchen", "192.0.2.21", 8362, old)              # answers where it is: stay
            self.inv._probes["kitchen"] = SimpleNamespace(ok=False, last_ok=now - 5, started_at=now - 600)
            self.inv._follow_moved("kitchen", "192.0.2.21", 8362, old)              # silent for 5 s only
            self.inv._follow_moved("kitchen", "192.0.2.20", 8362, old)              # registered where the book says
            self.assertEqual(tried, [])
            self.inv._probes["kitchen"] = SimpleNamespace(ok=False, last_ok=now - 60, started_at=now - 600)
            self.inv._follow_moved("kitchen", "192.0.2.21", 8362, old)
            self.inv._follow_moved("kitchen", "192.0.2.21", 8362, old)              # once a minute at most
            self.assertEqual(tried, [("kitchen", "192.0.2.21", "http://192.0.2.21:8362", old)])


if __name__ == "__main__":
    unittest.main()
