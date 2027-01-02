"""Announcing on the phone: the engine's half of N4.

The phone's `POST /announce` takes {"message": "..."} and its own least-privileged token; the hub holds that token in a
file it reads once and never logs. These tests run a stub phone on localhost — the request shape, the 300-character rule,
the token's absence from every error, and the difference between "no token file" and "the phone said no".
"""
import json
import os
import socket
import sys
import tempfile
import threading
import unittest
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
from unittest import mock  # noqa: E402

from owlnode.dsp import auth  # noqa: E402
from owlnode.dsp.phone import MAX_TEXT, Phone, PhoneError  # noqa: E402

TOKEN = "announce-token-for-tests"


class Stub(BaseHTTPRequestHandler):
    """A phone that records what the hub sent. `deny` makes it answer 401, `boom` 500."""
    seen = []
    deny = False
    boom = False

    def log_message(self, *a):
        pass

    def _json(self, code, body):
        data = json.dumps(body).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def do_GET(self):
        if self.path == "/health":
            return self._json(200, {"app": "nyx", "version": "test", "battery": {"level": 79}})
        return self._json(404, {"error": "not found"})

    def do_POST(self):
        n = int(self.headers.get("Content-Length") or 0)
        body = self.rfile.read(n) if n else b""
        Stub.seen.append({"path": self.path, "auth": self.headers.get("Authorization"),
                          "body": json.loads(body or b"{}")})
        if Stub.deny:
            return self._json(401, {"error": "unauthorized"})
        if Stub.boom:
            return self._json(500, {"error": "the voice loop is wedged"})
        return self._json(202, {"queued": "hello"})


class Announcing(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.srv = ThreadingHTTPServer(("127.0.0.1", 0), Stub)
        cls.port = cls.srv.server_address[1]
        threading.Thread(target=cls.srv.serve_forever, daemon=True).start()
        cls.keys = tempfile.mkdtemp(prefix="owl-keys-")
        cls.patch = mock.patch.object(auth, "KEY_DIR", cls.keys)
        cls.patch.start()
        cls.token = open(os.path.join(cls.keys, "phone-announce.token"), "w")
        cls.token.write(TOKEN + "\n")
        cls.token.close()
        os.chmod(cls.token.name, 0o600)

    @classmethod
    def tearDownClass(cls):
        cls.patch.stop()
        cls.srv.shutdown()
        os.unlink(cls.token.name)

    def setUp(self):
        Stub.seen.clear()
        Stub.deny = Stub.boom = False
        self.phone = Phone(f"127.0.0.1:{self.port}", self.token.name, log=lambda *a: None)

    def test_it_says_the_sentence_with_the_announce_token(self):
        out = self.phone.announce("  the   kitchen   is   done  ")
        self.assertEqual(out, {"queued": "hello"})
        self.assertEqual(len(Stub.seen), 1)
        s = Stub.seen[0]
        self.assertEqual(s["path"], "/announce")
        self.assertEqual(s["auth"], "Bearer " + TOKEN)
        self.assertEqual(s["body"], {"message": "the kitchen is done"})     # whitespace collapsed

    def test_health_is_open_and_needs_no_token(self):
        h = self.phone.health()
        self.assertEqual(h["app"], "nyx")
        self.assertFalse(Stub.seen)                       # /health is a GET: nothing recorded as an announce

    def test_the_300_character_rule_is_kept_here(self):
        with self.assertRaises(PhoneError) as e:
            self.phone.announce("x" * (MAX_TEXT + 1))
        self.assertIn(str(MAX_TEXT), str(e.exception))
        self.assertFalse(Stub.seen)                       # and nothing was sent

    def test_an_empty_sentence_is_refused(self):
        with self.assertRaises(PhoneError):
            self.phone.announce("   ")

    def test_a_refused_token_says_so_and_never_echoes_it(self):
        Stub.deny = True
        with self.assertRaises(PhoneError) as e:
            self.phone.announce("hello")
        self.assertIn("401", str(e.exception))
        self.assertNotIn(TOKEN, str(e.exception))

    def test_the_phones_own_error_comes_through(self):
        Stub.boom = True
        with self.assertRaises(PhoneError) as e:
            self.phone.announce("hello")
        self.assertIn("the voice loop is wedged", str(e.exception))

    def test_no_token_file_is_a_clear_refusal_not_a_crash(self):
        p = Phone(f"127.0.0.1:{self.port}", "missing.token", log=lambda *a: None)
        with self.assertRaises(PhoneError) as e:
            p.announce("hello")
        self.assertIn("not there", str(e.exception))
        self.assertFalse(Stub.seen)

    def test_an_unreachable_phone_says_where_it_looked(self):
        s = socket.socket()
        s.bind(("127.0.0.1", 0))
        dead = s.getsockname()[1]
        s.close()
        p = Phone(f"127.0.0.1:{dead}", self.token.name, log=lambda *a: None)
        with self.assertRaises(PhoneError) as e:
            p.announce("hello")
        self.assertIn(str(dead), str(e.exception))

    def test_no_address_is_its_own_message(self):
        with self.assertRaises(PhoneError) as e:
            Phone("", self.token.name, log=lambda *a: None).announce("hello")
        self.assertIn("no address", str(e.exception))

    def test_a_world_readable_token_file_is_noticed(self):
        said = []
        with tempfile.NamedTemporaryFile("w", dir=self.keys, suffix=".token", delete=False) as f:
            f.write(TOKEN + "\n")
            loose = f.name
        os.chmod(loose, 0o644)
        try:
            Phone(f"127.0.0.1:{self.port}", loose, log=lambda *a: said.append(" ".join(str(x) for x in a))).announce("hi")
            self.assertTrue(any("chmod 600" in s for s in said), said)
        finally:
            os.unlink(loose)


if __name__ == "__main__":
    unittest.main()
