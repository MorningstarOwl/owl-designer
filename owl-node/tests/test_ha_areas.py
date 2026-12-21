"""Home Assistant's rooms, as the designer asks for them: a stub HA, a cached answer, and no token in any error.

The registry is WebSocket-only in Home Assistant, so the hub reads it through `/api/template` — the stub renders the
same tab-separated lines the real template produces.
"""
import json
import os
import sys
import threading
import unittest
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
from owlnode.dsp.ha import AREA_TEMPLATE, Areas, HaError  # noqa: E402

TOKEN = "long-lived-token-for-tests"

# what the real template returns: one "area_id<TAB>name" line per area, no name for an area that has none
RENDERED = "master_bedroom\tMaster Bedroom\nliving_room\tLiving Room\nkitchen\tkitchen\nnameless\t\n"


class Stub(BaseHTTPRequestHandler):
    hits = 0
    deny = False
    junk = False
    seen = []

    def log_message(self, *a):
        pass

    def do_POST(self):
        Stub.hits += 1
        n = int(self.headers.get("Content-Length") or 0)
        body = self.rfile.read(n) if n else b"{}"
        Stub.seen.append({"path": self.path, "auth": self.headers.get("Authorization"),
                          "template": json.loads(body or b"{}").get("template")})
        if Stub.deny:
            self.send_response(401); self.end_headers(); return
        if self.path != "/api/template":
            self.send_response(404); self.end_headers(); return
        out = ("<b>junk</b>" if Stub.junk else RENDERED).encode()
        self.send_response(200)
        self.send_header("Content-Type", "text/plain; charset=utf-8")
        self.send_header("Content-Length", str(len(out)))
        self.end_headers()
        self.wfile.write(out)


class Rooms(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.srv = ThreadingHTTPServer(("127.0.0.1", 0), Stub)
        cls.url = f"http://127.0.0.1:{cls.srv.server_address[1]}"
        threading.Thread(target=cls.srv.serve_forever, daemon=True).start()

    @classmethod
    def tearDownClass(cls):
        cls.srv.shutdown()

    def setUp(self):
        Stub.hits = 0
        Stub.deny = Stub.junk = False
        Stub.seen.clear()

    def test_rooms_come_back_by_name_and_a_nameless_area_is_dropped(self):
        areas, cached = Areas(self.url, TOKEN, log=lambda *a: None).get()
        self.assertFalse(cached)
        self.assertEqual([a["name"] for a in areas], ["kitchen", "Living Room", "Master Bedroom"])   # sorted, ignoring case
        self.assertEqual(areas[1]["area_id"], "living_room")

    def test_it_asks_home_assistant_with_a_template_and_the_token(self):
        Areas(self.url, TOKEN, log=lambda *a: None).get()
        self.assertEqual(Stub.seen[0]["path"], "/api/template")
        self.assertEqual(Stub.seen[0]["auth"], "Bearer " + TOKEN)
        self.assertEqual(Stub.seen[0]["template"], AREA_TEMPLATE)

    def test_the_list_is_remembered_for_a_minute(self):
        a = Areas(self.url, TOKEN, log=lambda *a: None)
        a.get()
        a.get()
        self.assertEqual(Stub.hits, 1)
        a.get(fresh=True)
        self.assertEqual(Stub.hits, 2)                    # fresh=1 is what the designer's ⟳ does

    def test_no_token_says_so_and_asks_nothing(self):
        with self.assertRaises(HaError) as e:
            Areas(self.url, "", log=lambda *a: None).get()
        self.assertIn("OWL_HA_TOKEN", str(e.exception))
        self.assertEqual(Stub.hits, 0)
        self.assertFalse(Areas(self.url, "", log=lambda *a: None).configured())

    def test_a_refused_token_says_so_and_never_echoes_it(self):
        Stub.deny = True
        with self.assertRaises(HaError) as e:
            Areas(self.url, TOKEN, log=lambda *a: None).get()
        self.assertIn("refused", str(e.exception))
        self.assertNotIn(TOKEN, str(e.exception))

    def test_answer_that_is_not_our_lines_is_a_clear_failure(self):
        Stub.junk = True
        with self.assertRaises(HaError) as e:
            Areas(self.url, TOKEN, log=lambda *a: None).get()
        self.assertIn("unreadable", str(e.exception))

    def test_nobody_home_is_a_clear_failure(self):
        with self.assertRaises(HaError) as e:
            Areas("http://127.0.0.1:2", TOKEN, log=lambda *a: None).get()
        self.assertIn("not reachable", str(e.exception))


if __name__ == "__main__":
    unittest.main()
