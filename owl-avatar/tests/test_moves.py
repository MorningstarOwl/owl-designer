"""Her conversation moves, honest talking and her two looks, without a screen or a hub (the phone's tests/FaceMain.java):

  python3 -m unittest discover -s tests        (from owl-avatar/)
"""
import os, random, sys, tempfile, time, unittest

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
from owl_avatar import look
from owl_avatar.director import Director, heard
from owl_avatar.moves import Moves

UP = {"ha": "connected", "last_error": ""}


def manifest(more=False, sets=("body",), turns=("reading",), one_way=()):
    m = {}
    for s in sets:
        for k, n, use in (("listen-in", 60, (5, 50)), ("listen", 144, None), ("think-in", 60, (5, 50)), ("think", 144, None), ("think-long", 144, None),
                          ("talk", 144, None), ("happy", 60, (3, 50)), ("oops", 72, (3, 60))) + ((("idle", 144, None), ("talk-more", 144, None)) if more else ()):
            m[f"{s}/{k}"] = {"frames": n, **({"use": list(use)} if use else {}), **({"head": [[2] * n, [1] * n]} if "talk" in k else {})}
    for t in turns:
        m[f"turn/{t}"] = {"frames": 72, "use": [4, 60], **({"one_way": True} if t in one_way else {})}
    return m


CLIP = lambda n: {"frames": n, "fps": 12, "pingpong": False}
CLIPS = {"reading": {"loop": CLIP(96), "action": CLIP(60)}, "goth-cat": {"loop": CLIP(96), "action": CLIP(60)}, "goth-reading": {"loop": CLIP(96), "action": CLIP(60)}, "goth-sleep": {"loop": CLIP(96)}}


class Her:
    """She, told what the hub says, looked at every 20 ms."""

    def __init__(self, scene=None, seed=1, moves=None, night=None, goth_art=True):
        self.t, self.v, self.dark = time.mktime((2026, 12, 28, 13, 0, 0, 0, 0, -1)), dict(UP, state="wake"), False
        self.d = Director(rng=random.Random(seed), clips=CLIPS, moves=Moves(moves if moves is not None else manifest(), random.Random(seed)),
                          night=lambda now: self.dark, scene_ok=lambda sc: sc.name in CLIPS, outfit_ok=lambda o: o != "goth" or goth_art)
        self.d.next_blink = 1e12
        self.p = self.d.pose(self.t, self.v, True)
        if scene:
            self.d.start_scene(scene, self.t)

    def say(self, state, **timings):
        self.v = dict(UP, state=state, **({"timings": timings} if timings else {}))
        return self

    def doing(self):
        f = self.p.frame
        return "/".join(f.replace("clip:moves/", "").replace("clip:", "").split(":")[:-1]) if f.startswith("clip:") else f.split(".")[0]

    def acts(self, secs):
        """What she does for `secs`: [[what, how long]...]."""
        out, end = [], self.t + secs
        while self.t < end:
            self.t += 0.02
            self.p = self.d.pose(self.t, self.v, True)
            if not out or out[-1][0] != self.doing():
                out.append([self.doing(), 0.0])
            out[-1][1] += 0.02
        return out

    def order(self, secs):
        return [a for a, _ in self.acts(secs)]


class Talk(unittest.TestCase):
    def test_heard(self):
        self.assertTrue(heard({}))
        self.assertFalse(heard({"timings": {"detection": 10, "synthesize": 12}}))
        self.assertTrue(heard({"timings": {"detection": 10, "synthesize": 12, "reply_audio": 13}}))
        self.assertTrue(heard({"timings": {"detection": 10, "synthesize": 12, "reply_audio": 13, "played": 15}}), "one right after another")
        self.assertFalse(heard({"timings": {"detection": 10, "synthesize": 16, "reply_audio": 13, "played": 15}}), "more to come")

    def test_thinks_until_her_voice_is_there(self):
        for moves in (manifest(), {}):
            h = Her(moves=moves)
            h.say("listening").acts(2)
            h.say("processing").acts(2)
            h.say("responding", detection=1, synthesize=2)
            h.acts(3)
            self.assertEqual((h.p.mood, h.p.lips), ("processing", None))
            self.assertNotIn("talk", h.p.frame)
            h.say("responding", detection=1, synthesize=2, reply_audio=3)
            lips = set()
            for _ in range(60):
                h.acts(0.05)
                lips.add(h.p.lips if moves else h.p.frame)
            self.assertEqual(h.p.mood, "responding")
            self.assertGreaterEqual(len(lips), 4)
            h.say("wake").acts(0.02)
            self.assertIsNone(h.p.lips)


class InMoves(unittest.TestCase):
    def test_a_turn_from_a_scene(self):
        h = Her("reading")
        self.assertEqual(h.order(5), ["turn/reading", "reading/loop"])
        a = h.say("listening").acts(6)
        self.assertEqual([x for x, _ in a], ["turn/reading", "body/listen-in", "body/listen"])
        self.assertLessEqual(a[0][1], 1.25)
        a = h.say("processing").acts(16)
        self.assertEqual([x for x, _ in a], ["body/listen-in", "body/think-in", "body/think", "body/think-long", "body/think"])
        self.assertLessEqual(a[0][1], 0.4)
        a = h.say("responding").acts(2)
        self.assertEqual([x for x, _ in a], ["body/think-in", "body/talk"])
        self.assertLessEqual(a[0][1], 0.3)
        self.assertEqual(h.p.lips_at, (2, 1))
        self.assertEqual(h.p.at[0], 0.0)
        self.assertEqual(h.say("wake").order(4), ["body/happy", "neutral-1"])

    def test_a_scene_runs_out(self):
        h = Her("reading")
        h.acts(5)
        h.d.scene_until = h.t
        self.assertEqual(h.order(12)[-2:], ["turn/reading", "neutral-1"])

    def test_announcement(self):
        h = Her("reading")
        h.acts(4)
        self.assertEqual(h.say("responding").order(3), ["body/talk"])

    def test_no_moves_as_before(self):
        h = Her("reading", moves={})
        self.assertEqual(h.order(4), ["reading/loop"])
        self.assertIn("happy-1", h.say("listening").order(7))
        self.assertTrue(h.say("processing").order(2)[-1].startswith("thinking"))

    def test_standing(self):
        h = Her(moves=manifest(more=True))
        self.assertEqual(h.order(30)[:4], ["neutral-1", "body/idle", "neutral-1", "body/idle"])
        h.dark = True
        h.d.last_activity = h.t
        h.acts(6.1)
        self.assertNotIn("body/idle", h.order(20))
        self.assertEqual(h.say("responding").order(17), ["body/talk", "body/talk-more", "body/talk"])

    def test_told_anything_at_any_time(self):
        r, seen = random.Random(5), set()
        h = Her("reading", moves=manifest(more=True))
        frames = {**{"moves/" + k: v["frames"] for k, v in manifest(more=True).items()}, "reading/loop": 96, "reading/action": 60}
        for _ in range(1500):
            n = r.randrange(14)
            if n == 0:
                h.d.start_scene("reading", h.t)
            elif n == 1:
                h.d.oops(h.t)
            elif n == 2:
                h.d.tapped(h.t)
            else:
                h.say(r.choice(("listening", "processing", "responding", "wake")))
            for _ in range(r.randrange(1, 300 if r.randrange(10) == 0 else 60)):
                h.t += 0.04
                p = h.p = h.d.pose(h.t, h.v, True)
                seen.add(h.doing())
                if p.frame.startswith("clip:"):
                    _, a, b, i = p.frame.split(":")
                    self.assertTrue(1 <= int(i) <= frames[f"{a}/{b}"], p.frame)
                if p.lips:
                    self.assertEqual(h.v["state"], "responding")
        self.assertLessEqual({"body/" + k for k in ("happy", "idle", "listen", "listen-in", "oops", "talk", "talk-more", "think", "think-in", "think-long")}
                             | {"turn/reading", "reading/loop"}, seen)


class Looks(unittest.TestCase):
    GOTH = manifest(sets=("body", "goth"), turns=("reading", "goth-cat", "goth-sleep"))

    def test_no_pictures(self):
        h = Her(goth_art=False)
        self.assertFalse(h.d.look(True, h.t))
        self.assertEqual(h.d.outfit, "everyday")

    def test_there_and_back(self):
        h = Her("reading", moves=self.GOTH)
        h.acts(5)
        self.assertTrue(h.d.look(True, h.t))
        h.acts(2)
        self.assertEqual((h.p.outfit, h.p.scene), ("goth", None))
        self.assertFalse(h.d.emote("reading", h.t))
        self.assertEqual(h.say("listening").order(3), ["goth/listen-in", "goth/listen"])
        h.say("processing").acts(3)
        self.assertIsNone(h.p.layers["fx"])
        self.assertEqual(h.say("responding").order(3), ["goth/think-in", "goth/talk"])
        h.say("wake").acts(3)
        self.assertTrue(h.d.emote("goth-cat", h.t))
        a = h.acts(20)
        self.assertEqual([x for x, s in a if s > 0.05], ["turn/goth-cat", "goth-cat/action", "goth-cat/loop", "turn/goth-cat", "neutral-1"])
        self.assertLessEqual(sum(s for _, s in a[:-2]), 17)
        seen = set(h.order(240))
        self.assertIn("goth-reading/loop", seen)              # (not the last one again)
        self.assertFalse([s for s in seen if s.startswith(("reading", "body"))])
        self.assertTrue(h.d.look(False, h.t))
        h.acts(2)
        self.assertEqual(h.p.outfit, "everyday")

    def test_her_own_bed(self):
        h = Her(moves=self.GOTH)
        h.d.look(True, h.t, at_once=True)
        h.dark = True
        h.acts(60)
        self.assertEqual((h.doing(), h.p.place, h.p.outfit), ("goth-sleep/loop", "goth-sleep", "goth"))
        self.assertEqual(h.say("listening").order(4), ["turn/goth-sleep", "goth/listen-in", "goth/listen"])

    def test_words(self):
        for want, ts in ((look.GOTH, ("Go goth.", "Hey Nyx, switch to your gothic look, please.", "put on your black outfit")),
                         (look.USUAL, ("go back to your colorful look", "Show me your normal look")), (look.OTHER, ("Change your look.", "wear something else")),
                         (None, ("show me black", "What does gothic mean?", "change the lights to pink", "go to sleep", ""))):
            for t in ts:
                self.assertEqual(look.asked(t), want, t)

    def test_kept(self):
        with tempfile.TemporaryDirectory() as d:
            p = os.path.join(d, "look")
            self.assertEqual(look.load(p), look.USUAL)
            look.save(look.GOTH, p)
            self.assertEqual(look.load(p), look.GOTH)


if __name__ == "__main__":
    unittest.main()
