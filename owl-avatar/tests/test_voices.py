"""Her voice, chosen on the screen: against a pretend Home Assistant (its websocket and one service) and a pretend hub.

  python3 -m unittest discover -s tests        (from owl-avatar/)
"""
import base64, hashlib, http.server, json, os, struct, sys, threading, time, unittest

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
from owl_avatar.voices import FIELDS, Voices, title

NAMES = [("nyx", "Her own (as on the phones)"), ("nyx-cute", "Cute (soft and lively)"), ("nyx-dark", "Dark")]


class House:
    """Home Assistant and the hub, on one port."""

    def __init__(self, admin=True, timer="nyx", long=False):
        self.admin, self.timer, self.long = admin, timer, long
        self.pipes = [{"id": "a", "tts_engine": "tts.other", "tts_voice": "x", "name": "Other"},
                      {**dict.fromkeys(FIELDS), "id": "b", "tts_engine": "tts.nyx", "tts_language": "en_US", "language": "en", "tts_voice": "nyx",
                       "name": "Room", "prefer_local_intents": False, "conversation_engine": "hermes"}]
        self.updates, self.said, self.hub = [], [], []
        house = self

        class H(http.server.BaseHTTPRequestHandler):
            def log_message(self, *a):
                pass

            def _json(self, d):
                b = json.dumps(d).encode()
                self.send_response(200)
                self.send_header("Content-Length", str(len(b)))
                self.end_headers()
                self.wfile.write(b)

            def do_POST(self):
                body = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
                (house.hub if "/dsp/" in self.path else house.said).append((self.path, body))
                self._json({})

            def do_GET(self):
                if self.path != "/api/websocket":
                    return self._json({"timer_alarm": {"tts_voice": house.timer}})
                k = base64.b64encode(hashlib.sha1((self.headers["Sec-WebSocket-Key"] + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").encode()).digest())
                self.wfile.write(b"HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: " + k + b"\r\n\r\n")
                self.close_connection = True
                self.put({"type": "auth_required"})
                ok = self.get()["access_token"] == "good"
                self.put({"type": "auth_ok" if ok else "auth_invalid"})
                while ok and (m := self.get()):
                    self.frame(9, b"ping")
                    self.put({"id": m["id"], "type": "event", "event": {}})
                    self.put({"id": m["id"], "type": "result", **house.answer(m)})

            def frame(self, op, d, last=True):
                n = len(d)
                self.wfile.write(bytes([(0x80 if last else 0) | op]) + (bytes([n]) if n < 126 else bytes([126]) + struct.pack(">H", n) if n < 65536
                                                                       else bytes([127]) + struct.pack(">Q", n)) + d)

            def put(self, m):
                d = json.dumps(m).encode()
                self.frame(1, d[:20], False)                   # in two parts, as the protocol allows
                self.frame(0, d[20:])

            def get(self):
                while True:
                    h = self.rfile.read(2)
                    if len(h) < 2:
                        return None
                    n = h[1] & 127
                    n = struct.unpack(">H", self.rfile.read(2))[0] if n == 126 else n
                    k = self.rfile.read(4)
                    d = bytes(b ^ k[i % 4] for i, b in enumerate(self.rfile.read(n)))
                    if h[0] & 15 == 1:
                        return json.loads(d)

        self.srv = http.server.ThreadingHTTPServer(("127.0.0.1", 0), H)
        self.srv.daemon_threads = True
        threading.Thread(target=self.srv.serve_forever, daemon=True).start()
        self.at = f"127.0.0.1:{self.srv.server_port}"

    def answer(self, m):
        if m["type"] == "assist_pipeline/pipeline/list":
            return {"success": True, "result": {"pipelines": self.pipes, "pad": "x" * (70_000 if self.long else 0)}}
        if m["type"] == "tts/engine/voices":
            return {"success": True, "result": {"voices": [{"voice_id": a, "name": b} for a, b in NAMES] if m["language"] == "en_US" else None}}
        if not self.admin:
            return {"success": False, "error": {"code": "unauthorized", "message": "Unauthorized"}}
        self.updates.append(m)
        self.pipes[1]["tts_voice"] = m["tts_voice"]
        return {"success": True, "result": {}}


class Choice(unittest.TestCase):
    def her(self, house, token="good", device="room"):
        self.addCleanup(house.srv.server_close)
        self.addCleanup(house.srv.shutdown)
        return Voices("http://" + house.at, token, hub=house.at, device=device, log=lambda *a: None)

    def wait(self, what):
        end = time.time() + 5
        while not what() and time.time() < end:
            time.sleep(0.01)
        self.assertTrue(what())

    def test_list(self):
        v = self.her(House(long=True))
        v._refresh()
        d = v.snapshot()
        self.assertEqual((d["ok"], d["chosen"], d["voices"][1]), (True, "nyx", ("nyx-cute", "Cute", "soft and lively")))
        self.assertEqual(title("Dark"), ("Dark", ""))

    def test_choose_changes_only_the_voice(self):
        h = House()
        v = self.her(h)
        v._refresh()
        before = dict(h.pipes[1])
        v.choose("nyx-cute")
        self.wait(lambda: h.said)
        self.assertEqual({k: h.updates[0][k] for k in FIELDS}, {**{k: before[k] for k in FIELDS}, "tts_voice": "nyx-cute"})
        self.assertEqual((h.updates[0]["pipeline_id"], len(h.updates), h.pipes[0]["tts_voice"]), ("b", 1, "x"))
        self.assertEqual(h.hub, [("/api/dsp/voice/timer-alarm", {"tts_voice": "nyx-cute", "source": "her screen"})])
        self.assertEqual((h.said[0][0], h.said[0][1]["device_id"]), ("/api/services/assist_satellite/announce", "room"))
        self.assertEqual((v.snapshot()["chosen"], v.snapshot()["wanted"]), ("nyx-cute", None))

    def test_timer_line_of_another_engine_stays(self):
        h = House(timer="house")
        v = self.her(h)
        v._refresh()
        v.choose("nyx-dark")
        self.wait(lambda: h.said)
        self.assertEqual(h.hub, [])

    def test_no_administrator(self):
        h = House(admin=False)
        v = self.her(h)
        v._refresh()
        v.choose("nyx-cute")
        self.wait(lambda: v.snapshot()["note"] and v.snapshot()["wanted"] is None)
        self.assertEqual((v.snapshot()["chosen"], h.said, h.hub), ("nyx", [], []))

    def test_wrong_token_unknown_voice_nobody_there(self):
        v = self.her(House(), token="bad")
        v._refresh()
        self.assertIs(v.snapshot()["ok"], False)
        h = House()
        v = self.her(h)
        v._refresh()
        v.choose("somebody")
        self.wait(lambda: v.snapshot()["note"])
        self.assertEqual(h.updates, [])
        v = Voices("http://127.0.0.1:9", "good", log=lambda *a: None)
        v._refresh()
        self.assertIs(v.snapshot()["ok"], False)


if __name__ == "__main__":
    unittest.main()
