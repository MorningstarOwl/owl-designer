"""Her personality, chosen on the screen or by voice: against a pretend Home Assistant (one dropdown helper).

  python3 -m unittest discover -s tests        (from owl-avatar/)
"""
import http.server, json, os, random, sys, tempfile, threading, time, unittest

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
from owl_avatar.director import FLOURISHES, Director
from owl_avatar.tone import ABOUT, BACK, COZY, EXECUTIVE, FLIRTY, MYSTERIOUS, SAYS, SWEET, WITTY, Tones, asked, midnight

ID = "input_select.nyx_living_room_personality"


class House:
    def __init__(self):
        self.state, self.said, self.down = FLIRTY, [], False
        house = self

        class H(http.server.BaseHTTPRequestHandler):
            def log_message(self, *a):
                pass

            def _json(self, d, code=200):
                b = json.dumps(d).encode()
                self.send_response(code)
                self.send_header("Content-Length", str(len(b)))
                self.end_headers()
                self.wfile.write(b)

            def do_GET(self):
                ok = self.headers["Authorization"] == "Bearer good" and not house.down and self.path == "/api/states/" + ID
                self._json({"state": house.state, "attributes": {"options": list(ABOUT)}} if ok else {}, 200 if ok else 503)

            def do_POST(self):
                body = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
                if self.path.endswith("select_option"):
                    house.state = body["option"]
                else:
                    house.said.append((self.path, body["message"]))
                self._json([])

        self.srv = http.server.ThreadingHTTPServer(("127.0.0.1", 0), H)
        self.srv.daemon_threads = True
        threading.Thread(target=self.srv.serve_forever, daemon=True).start()


class Words(unittest.TestCase):
    def test_asked(self):
        for text, want in {"Be sweet.": (SWEET, False), "Hey Nyx, be sweet today": (SWEET, False), "Always be professional.": (EXECUTIVE, True),
                           "be sweet from now on": (SWEET, True), "Please be more professional": (EXECUTIVE, False), "be a little less flirty": (SWEET, False),
                           "stop flirting": (SWEET, False), "Stop flirting with me, please": (SWEET, False), "be less professional": (BACK, False),
                           "Be yourself again.": (BACK, False), "go back to normal": (BACK, False), "switch to executive mode": (EXECUTIVE, False),
                           "be the executive officer": (EXECUTIVE, False), "flirt more": (FLIRTY, False), "be playful with us": (FLIRTY, False),
                           "Always be witty": (WITTY, True), "be funnier": (WITTY, False), "Be cozy today.": (COZY, False), "be cosy": (COZY, False),
                           "switch to mysterious mode": (MYSTERIOUS, False), "be a little more mysterious": (MYSTERIOUS, False), "be less sarcastic": (BACK, False),
                           "go back to your cozy self": (COZY, False), "be less sweet": (FLIRTY, False)}.items():
            self.assertEqual(asked(text), want, text)

    def test_about_something_else(self):
        for text in ("turn off the lights", "play something sweet", "be quiet", "what's a professional kitchen", "is it nice today", "set the lights to sweet dreams",
                     "how do I be more professional at work", "switch to your gothic look", "be home by nine", "", None,
                     "use your cozy voice", "switch to your executive voice", "make the living room cozy", "play something mysterious", "tell me a funny story",
                     "dry the towels", "be careful"):
            self.assertIsNone(asked(text), text)


class Choice(unittest.TestCase):
    def her(self, house, token="good", at=None):
        self.addCleanup(house.srv.server_close)
        self.addCleanup(house.srv.shutdown)
        self.now = at or time.mktime((2026, 12, 29, 20, 0, 0, 0, 0, -1))
        d = tempfile.TemporaryDirectory()
        self.addCleanup(d.cleanup)
        self.path = os.path.join(d.name, "p.json")
        return self.again(house, token)

    def again(self, house, token="good"):
        return Tones(f"http://127.0.0.1:{house.srv.server_port}", token, device="room", path=self.path, log=lambda *a: None, clock=lambda: self.now)

    def done(self, t):
        end = time.time() + 5
        time.sleep(0.02)
        while time.time() < end and t.busy.locked():
            time.sleep(0.01)
        self.assertFalse(t.busy.locked())
        time.sleep(0.05)

    def test_a_tap_stays_and_she_answers(self):
        h = House()
        t = self.her(h)
        t.choose(SWEET)
        self.done(t)
        self.assertEqual((h.state, t.snapshot()["chosen"], t.usual, t.formal()), (SWEET, SWEET, None, False))
        self.assertEqual(h.said, [("/api/services/assist_satellite/announce", "Of course. Sweet it is.")])
        self.now += 3 * 86400
        t._refresh()
        self.assertEqual(h.state, SWEET)

    def test_each_of_the_six(self):
        h = House()
        t = self.her(h)
        self.assertEqual(set(ABOUT), set(SAYS))
        for which in ABOUT:
            t.choose(which)
            self.done(t)
            self.assertEqual((h.state, h.said[-1][1], t.formal()), (which, SAYS[which], which == EXECUTIVE))

    def test_by_voice_until_midnight_even_after_a_restart(self):
        h = House()
        t = self.her(h)
        self.assertTrue(t.say("Be professional today."))
        self.done(t)
        self.assertEqual((h.state, t.formal(), h.said), (EXECUTIVE, True, []))
        self.assertTrue(t.say("be sweet"))                     # another one the same evening: Flirty is still what comes back
        self.done(t)
        t = self.again(h)
        self.now = midnight(self.now) - 5
        t._refresh()
        self.assertEqual((h.state, t.snapshot()["until"] > 0), (SWEET, True))
        self.now += 10
        h.down = True
        t._refresh()
        self.assertEqual((h.state, t.snapshot()["ok"]), (SWEET, False))
        h.down = False                                         # Home Assistant was away at midnight: it is done when it's back
        t._refresh()
        self.assertEqual((h.state, t.usual, os.path.exists(self.path)), (FLIRTY, None, False))

    def test_always_and_back(self):
        h = House()
        t = self.her(h)
        self.assertFalse(t.say("be yourself again"))           # nothing to go back from: her look's words may mean it
        t.say("be sweet")
        self.done(t)
        t.say("be yourself again")
        self.done(t)
        self.assertEqual((h.state, t.usual), (FLIRTY, None))
        t.say("be sweet")
        self.done(t)
        t.say("always be sweet")
        self.done(t)
        self.assertEqual((h.state, t.usual), (SWEET, None))

    def test_a_choice_made_elsewhere_stays(self):
        h = House()
        t = self.her(h)
        t.say("be sweet")
        self.done(t)
        h.state = EXECUTIVE                                    # in Home Assistant
        t._refresh()
        self.now += 86400
        t._refresh()
        self.assertEqual((h.state, t.usual, t.formal()), (EXECUTIVE, None, True))

    def test_nobody_there(self):
        h = House()
        t = self.her(h, token="bad")
        t.choose(SWEET)
        self.done(t)
        d = t.snapshot()
        self.assertEqual((h.state, h.said, d["wanted"], bool(d["note"]), t.usual), (FLIRTY, [], None, True, None))

    def test_midnight(self):
        self.assertEqual(time.localtime(midnight(time.mktime((2026, 12, 31, 23, 59, 0, 0, 0, -1))))[:5], (2027, 1, 1, 0, 0))


class Face(unittest.TestCase):
    def finished(self, formal):
        """What she does after each of 40 conversations: which happy faces, and whether a heart shows."""
        d, now, kinds, hearts = Director(rng=random.Random(3)), 1000.0, set(), False
        d.formal = formal
        for i in range(40):
            for state in ("listening", "processing", "responding", "idle"):
                now += 1.0
                p = d.pose(now, {"state": state, "runs": i, "last_ok": True, "run_started": i}, True)
            if d.shown_mood == "happy":
                kinds.add(d.happy_kind)
                hearts = hearts or p.layers["fx"] == "fx-heart"
            now += 20.0
            d.pose(now, {"state": "idle"}, True)
        return kinds, hearts

    def test_no_winks_no_hearts(self):
        self.assertEqual(self.finished(True), ({"happy"}, False))
        self.assertEqual(self.finished(False), ({"happy", "wink", "excited"}, True))


if __name__ == "__main__":
    unittest.main()
