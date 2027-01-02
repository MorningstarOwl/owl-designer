"""The Network page's Video grid: which TV shows what, switching one, and a draft on somebody's canvas meanwhile."""
import copy, json, os, sys, tempfile, threading, unittest
from types import SimpleNamespace
from unittest import mock

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from owlnode.dsp import blocks as B, deploy as D, pictures as P, screen as V  # noqa: E402
from owlnode.dsp.compiler import CompileError, compile_design  # noqa: E402
from owlnode.dsp.controls import Controls  # noqa: E402
from test_compiler_senders import FakeInv  # noqa: E402

TYPES = B.load([os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "dsp", "blocks")])


def house():
    """Two TVs; the bedroom's follows the living room's by wire and rests on nothing."""
    return {"name": "House", "blocks": [
        {"id": "mm", "type": "computer", "label": "Media Machine", "params": {"address": "192.0.2.10"}},
        {"id": "pc", "type": "computer", "label": "New computer", "params": {}},
        {"id": "cam", "type": "rtsp", "label": "Front door", "params": {"url": "rtsp://192.0.2.20/secret"}},
        {"id": "tv1", "type": "screen", "label": "Living room TV", "host": "loud", "params": {"rest": "in1"}},
        {"id": "tv2", "type": "screen", "label": "Bedroom TV", "host": "bed", "params": {"rest": "Nothing"}},
        {"id": "vol", "type": "gain", "params": {"gain_db": -3}}],
        "wires": [{"id": "wpic1", "from": "mm|picture", "to": "tv1|in1"}, {"id": "wfol2", "from": "tv1|picture", "to": "tv2|in2"}]}


def params(design, bid):
    return next(b for b in design["blocks"] if b["id"] == bid)["params"]


class Routing(unittest.TestCase):
    def test_a_wired_source_needs_no_new_wire(self):
        d = house()
        new = P.routed(d, TYPES, "tv2", "tv1")
        self.assertEqual((params(new, "tv2"), new["wires"]), ({"show": "Automatic", "rest": "in2"}, d["wires"]))
        self.assertEqual(d, house())                                # the one that runs is not touched

    def test_a_new_source_gets_a_wire_into_the_first_free_input(self):
        new = P.routed(house(), TYPES, "tv2", "mm", taken={"wpic2"})
        self.assertEqual(new["wires"][-1], {"id": "wpic3", "from": "mm|picture", "to": "tv2|in1"})
        self.assertEqual(params(new, "tv2")["rest"], "in1")
        new = P.routed(new, TYPES, "tv2", "cam")
        self.assertEqual(new["wires"][-1], {"id": "wpic2", "from": "cam|video", "to": "tv2|in3"})

    def test_nothing_keeps_the_wires(self):
        d = house()
        params(d, "tv1")["show"] = "in1"                            # held by name in Home Assistant
        new = P.routed(d, TYPES, "tv1", None)
        self.assertEqual((params(new, "tv1"), new["wires"]), ({"show": "Automatic", "rest": "Nothing"}, d["wires"]))

    def test_what_cannot_be_is_refused_in_words(self):
        d = house()
        for tv, src, why in (("tv1", "tv1", "itself"), ("tv1", "tv2", "follow another TV itself"), ("tv1", "pc", "no address"), ("tv1", "vol", "no picture"), ("tv1", "gone", "no picture"),
                             ("vol", "mm", "no Screen block")):
            with self.assertRaises(P.RouteError) as e:
                P.routed(d, TYPES, tv, src)
            self.assertIn(why, str(e.exception))
        d["blocks"] += [{"id": f"c{i}", "type": "computer", "params": {"address": "192.0.2.30"}} for i in range(5)]
        for i in range(5):
            d = P.routed(d, TYPES, "tv1", f"c{i}")
        with self.assertRaises(P.RouteError) as e:
            P.routed(d, TYPES, "tv1", "cam")
        self.assertIn("all 6 picture inputs", str(e.exception))

    def test_it_agrees_with_the_compiler(self):
        """Every cell of the grid: what it offers compiles, and no wire it refuses between TVs would."""
        inv = FakeInv()
        inv.cfg = SimpleNamespace(name="hub", ip="192.0.2.1")
        inv.sats = {h: SimpleNamespace(url=f"http://{h}:8362", ok=True) for h in ("loud", "bed", "attic")}
        d = house()
        d["blocks"].append({"id": "tv3", "type": "screen", "label": "Attic", "host": "attic"})
        for s in P.table(d, TYPES)["screens"]:
            for src in ("mm", "cam", "tv1", "tv2", "tv3"):
                if src in s["refuses"]:
                    bad = dict(d, wires=d["wires"] + [{"id": "x", "from": f"{src}|picture", "to": f"{s['block']}|in6"}])
                    with self.assertRaises(CompileError, msg=(s["block"], src)):
                        compile_design(bad, inv, TYPES, strict=False)
                else:
                    self.assertEqual(compile_design(P.routed(d, TYPES, s["block"], src), inv, TYPES, strict=False).errors, [])

    def test_the_table(self):
        heard = {"tv1": {"on": "in1", "how": "rest", "hdmi": True, "trouble": None}, "tv2": {"on": V.PHONE, "how": "cast"}}
        t = P.table(house(), TYPES, "hub", heard.get)
        self.assertEqual([(s["block"], s["kind"]) for s in t["sources"]], [("mm", "computer"), ("pc", "computer"), ("cam", "camera"), ("tv1", "screen")])
        self.assertEqual(t["sources"][0]["detail"], "1080p60 H.265, up to 20 Mb/s")
        self.assertNotIn("secret", json.dumps(t))
        one, two = t["screens"]
        self.assertEqual((one["source"], one["resting"], one["on"], one["hdmi"], one["reports"]),
                         ("mm", "Media Machine", {"source": "mm", "name": "Media Machine", "how": "rest"}, True, True))
        self.assertEqual((two["source"], two["resting"], two["on"], two["reports"]), (None, "Nothing", {"source": None, "name": "Phone", "how": "cast"}, False))
        self.assertIsNone(P.table(house(), TYPES)["screens"][0]["on"])
        self.assertEqual(P.table({}, TYPES), {"sources": [], "casts": [], "screens": []})


def nyx(**p):
    """The house with a Nyx cast block on each TV's machine, as it was before their pictures had wires."""
    d = house()
    d["blocks"] += [{"id": "cast1", "type": "cast", "label": "Nyx cast", "host": "loud", "params": {"room": "Living room"}}, {"id": "cast2", "type": "cast", "host": "bed"}]
    d["wires"].append({"id": "wc", "from": "cast1|out", "to": "vol|in"})
    next(b for b in d["blocks"] if b["id"] == "vol")["host"] = "loud"
    params(d, "tv1").update(p)
    return d


def inventory():
    inv = FakeInv()
    inv.cfg = SimpleNamespace(name="hub", ip="192.0.2.1")
    inv.sats = {h: SimpleNamespace(url=f"http://{h}:8362", ok=True) for h in ("loud", "bed", "attic")}
    return inv


class NyxCast(unittest.TestCase):
    def phones(self, d, bid="tv1", host="loud"):
        """Whether the TV's machine is told to take phones."""
        sh = compile_design(d, inventory(), TYPES, strict=False).shares[host]
        self.assertEqual("--no-phones" not in sh["procs"][bid], sh["blocks"][bid]["params"]["phones"])       # the node renders it from these itself
        return sh["blocks"][bid]["params"]["phones"]

    def test_a_design_from_before_goes_on_as_it_was(self):
        old = nyx()
        params(old, "tv2")["phones"] = False
        new = P.current(old, TYPES, "hub")
        self.assertEqual([w for w in new["wires"] if w not in old["wires"]], [{"id": "wnyx1", "from": "cast1|picture", "to": "tv1|cast"}])
        self.assertEqual((self.phones(new), self.phones(new, "tv2", "bed")), (True, False))
        self.assertEqual(old, dict(nyx(), blocks=old["blocks"]))                # not touched itself
        self.assertIs(P.current(new, TYPES, "hub"), new)
        cut = dict(new, wires=old["wires"])
        self.assertIs(P.current(cut, TYPES, "hub"), cut)                        # a wire that somebody took away stays away
        self.assertFalse(self.phones(cut))

    def test_what_is_no_design_is_left_alone(self):
        for d in (None, {}, [], {"blocks": None, "wires": []}, {"blocks": [1, {"id": None}, {"id": "x", "type": "gone"}], "wires": [None]}):
            got = P.current(d, TYPES, "hub")
            self.assertEqual({**got, "version": None} if isinstance(got, dict) else got, {**d, "version": None} if isinstance(d, dict) else d)

    def test_a_machine_without_a_name_is_the_hub(self):
        d = {"blocks": [{"id": "s", "type": "screen"}, {"id": "c", "type": "cast", "host": "hub"}], "wires": []}
        self.assertEqual(len(P.current(d, TYPES, "hub")["wires"]), 1)
        self.assertIsNone(P.refusal(d, TYPES, "s", "c", "hub"))
        self.assertNotIn("--no-phones", compile_design(P.current(d, TYPES, "hub"), FakeInv(), TYPES).procs["s"])

    def test_on_and_off(self):
        d = P.current(nyx(), TYPES, "hub")
        off = P.casting(d, TYPES, "tv1", None, hub="hub")
        self.assertEqual((off["wires"], params(off, "tv1")), (d["wires"], {"rest": "in1", "phones": False}))
        self.assertFalse(self.phones(off))
        on = P.casting(off, TYPES, "tv1", "cast1", hub="hub")
        self.assertEqual(on["wires"], d["wires"])
        self.assertTrue(self.phones(on))
        bare = dict(off, wires=nyx()["wires"])
        self.assertEqual(P.casting(bare, TYPES, "tv1", "cast1", {"wnyx1"}, "hub")["wires"][-1], {"id": "wnyx2", "from": "cast1|picture", "to": "tv1|cast"})

    def test_a_source_held_by_name_becomes_what_it_rests_on(self):
        d = P.current(nyx(show="in1", rest="Nothing"), TYPES, "hub")
        got = params(P.casting(d, TYPES, "tv1", "cast1", hub="hub"), "tv1")
        self.assertEqual((got["show"], got["rest"]), (V.AUTO, "in1"))
        d = P.current(nyx(show=V.PHONE), TYPES, "hub")
        self.assertEqual(params(P.casting(d, TYPES, "tv1", "cast1", hub="hub"), "tv1")["show"], V.PHONE)
        self.assertEqual(params(P.casting(d, TYPES, "tv1", None, hub="hub"), "tv1")["show"], V.AUTO)

    def test_the_grid_and_the_compiler_refuse_the_same(self):
        d = P.current(nyx(), TYPES, "hub")
        for tv, card in (("tv1", "cast2"), ("tv2", "cast1")):
            self.assertIn("straight to the TV's machine", P.refusal(d, TYPES, tv, card, "hub"))
            with self.assertRaises(P.RouteError):
                P.casting(d, TYPES, tv, card, hub="hub")
            bad = dict(d, wires=[w for w in d["wires"] if w["to"] != f"{tv}|cast"] + [{"id": "x", "from": f"{card}|picture", "to": f"{tv}|cast"}])
            with self.assertRaises(CompileError) as e:
                compile_design(bad, inventory(), TYPES, strict=False)
            self.assertIn("straight to the TV's machine", str(e.exception))

    def test_only_casts_go_into_the_cast_input(self):
        for a, b, why in (("mm|picture", "tv2|cast", "takes the picture of a Nyx cast block only"), ("cast2|picture", "tv2|in1", "goes into the Nyx cast input"),
                          ("cast2|picture", "tv2|cast", "already takes the casts"), ("cast1|picture", "vol|in", "video into audio")):
            d = P.current(nyx(), TYPES, "hub")
            d["wires"] = [w for w in d["wires"] if w["to"] != "tv2|cast" or "already" in why] + [{"id": "x", "from": a, "to": b}]
            with self.assertRaises(CompileError, msg=why) as e:
                compile_design(d, inventory(), TYPES, strict=False)
            self.assertIn(why, str(e.exception))

    def test_the_table(self):
        d = P.current(nyx(), TYPES, "hub")
        d["devices"] = {"pw:loud:spk": {"seen": {"label": "Speakers"}}}
        d["wires"].append({"id": "wd", "from": "cast1|out", "to": "pw:loud:spk|in"})
        t = P.table(d, TYPES, "hub", levels={"cast1.out.level": {"signal": True, "stale": False}, "cast2.out.level": {"signal": True, "stale": True}})
        self.assertEqual(t["casts"], [
            {"block": "cast1", "label": "Nyx cast", "host": "loud", "room": "Living room", "sound": {"to": [TYPES["gain"].label, "Speakers"], "signal": True}},
            {"block": "cast2", "label": "Nyx cast", "host": "bed", "room": "Nyx cast", "sound": {"to": [], "signal": None}}])
        self.assertEqual([s["cast"] for s in t["screens"]], ["cast1", "cast2"])
        self.assertEqual([set(s["refuses"]) & {"cast1", "cast2"} for s in t["screens"]], [{"cast2"}, {"cast1"}])
        self.assertNotIn("cast1", [s["block"] for s in t["sources"]])           # not something a TV rests on
        self.assertIsNone(P.table(P.casting(d, TYPES, "tv1", None), TYPES, "hub")["screens"][0]["cast"])

    def test_a_new_tv_takes_the_casts_of_its_machine(self):
        d = nyx()
        d["blocks"].append({"id": "c3", "type": "cast", "host": "attic"})
        for phones, n in ((True, 1), (False, 0)):
            new = P.with_screen(d, TYPES, "attic", "screen1", "Attic", {"phones": phones})
            self.assertEqual(sum(w["to"] == "screen1|cast" for w in new["wires"]), n)


class Running:
    """A Deployer with the deploy itself left out."""

    def setUp(self):
        d = tempfile.TemporaryDirectory()
        self.addCleanup(d.cleanup)
        self.draft = os.path.join(d.name, "draft.json")
        self.enterContext(mock.patch.object(D, "DRAFT", self.draft))
        self.dep = dep = D.Deployer.__new__(D.Deployer)
        dep.lock, dep.types, dep.design, dep.state = threading.RLock(), TYPES, house(), {"deployed_at": 100.0}
        dep.cfg, dep.desired = SimpleNamespace(name="hub"), SimpleNamespace(block_host={"tv1": "loud", "tv2": "bed"})
        dep.sats = {"loud": SimpleNamespace(ok=True), "bed": SimpleNamespace(ok=True)}
        self.applied = []

        def apply(design, reason, strict):
            self.applied.append((reason, strict))
            dep.design, dep.state = design, {"deployed_at": 200.0}
            return {"ok": True}
        dep.apply = apply

    def save(self, design, at):
        with open(self.draft, "w") as f:
            json.dump(dict(design, based_on={"name": "House", "deployed_at": at}), f)

    def saved(self):
        with open(self.draft) as f:
            return json.load(f)


class Switch(Running, unittest.TestCase):
    def test_the_draft_gets_the_route_and_stays_current(self):
        work = house()
        params(work, "vol")["gain_db"] = -9                         # what somebody is working on
        work["wires"].append({"id": "wpic2", "from": "cam|video", "to": "tv1|in2"})
        self.save(work, 100.0)
        self.assertTrue(self.dep.route_picture("tv2", "mm")["changed"])
        got = self.saved()
        self.assertEqual(got["based_on"]["deployed_at"], 200.0)
        self.assertEqual((params(got, "vol")["gain_db"], params(got, "tv2")["rest"]), (-9, "in1"))
        self.assertEqual(got["wires"][-1], {"id": "wpic3", "from": "mm|picture", "to": "tv2|in1"})
        self.assertEqual(self.dep.design["wires"][-1], got["wires"][-1])       # the same wire in both, or the canvas would show a change
        self.assertEqual(params(self.dep.design, "vol")["gain_db"], -3)        # and unfinished work does not go live

    def test_a_draft_that_changes_the_same_choice_keeps_it(self):
        work = house()
        params(work, "tv2")["rest"] = "in2"
        self.save(work, 100.0)
        self.dep.route_picture("tv2", "mm")
        self.assertEqual((params(self.saved(), "tv2")["rest"], self.saved()["based_on"]["deployed_at"]), ("in2", 200.0))

    def test_casts_reach_the_draft_too(self):
        self.dep.design = P.current(nyx(), TYPES, "hub")
        work = nyx()                                                # saved by the version before: no wires for the pictures
        params(work, "vol")["gain_db"] = -9
        self.save(work, 100.0)
        self.assertTrue(self.dep.route_cast("tv1", None)["changed"])
        got = self.saved()
        self.assertEqual((params(got, "tv1")["phones"], params(got, "vol")["gain_db"], got["based_on"]["deployed_at"]), (False, -9, 200.0))
        self.assertEqual(got["wires"], self.dep.design["wires"])
        with self.assertRaises(D.DeployError):
            self.dep.route_cast("tv1", "cast2")

    def test_an_old_draft_is_left_alone(self):
        self.save(house(), 50.0)
        before = self.saved()
        self.dep.route_picture("tv2", "mm")
        self.assertEqual(self.saved(), before)

    def test_no_draft(self):
        self.dep.route_picture("tv2", "mm")
        self.assertFalse(os.path.exists(self.draft))
        self.assertEqual(self.applied, [("picture", False)])

    def test_what_is_on_already_restarts_nothing(self):
        self.dep.route_picture("tv2", "mm")
        self.assertFalse(self.dep.route_picture("tv2", "mm")["changed"])
        self.assertEqual(len(self.applied), 1)

    def test_a_machine_that_is_away_changes_nothing(self):
        self.dep.sats["bed"].ok = False
        for tv, src in (("tv2", "mm"), ("tv1", "pc")):
            with self.assertRaises(D.DeployError):
                self.dep.route_picture(tv, src)
        self.assertEqual((self.applied, self.dep.design), ([], house()))


class NewTv(Running, unittest.TestCase):
    """Deployer.add_screen: the answer to "Which TV is this?", while somebody may be at work on the canvas."""
    P = {"tv": "media_player.kitchen", "tv_input": "HDMI\xa02", "sink": "screen", "phones": False, "jellyfin": False}
    OUT = "pw:kitchen:alsa_output.platform-hdmi.hdmi-stereo"

    def setUp(self):
        super().setUp()
        self.dep.sats["kitchen"] = SimpleNamespace(ok=True)

    def test_it_joins_the_running_design_and_the_draft(self):
        work = house()
        params(work, "vol")["gain_db"] = -9
        work["blocks"].append({"id": "screen1", "type": "screen", "label": "Office", "host": "office", "params": {}})       # not deployed yet
        work["wires"].append({"id": "wtv1", "from": "screen1|out", "to": "vol|in"})
        self.save(work, 100.0)
        r = self.dep.add_screen("kitchen", "Kitchen TV", self.P, self.OUT)
        self.assertEqual((r["changed"], r["block"]), (True, "screen2"))
        new = self.dep.design
        self.assertEqual(new["blocks"][-1], {"id": "screen2", "type": "screen", "host": "kitchen", "label": "Kitchen TV", "params": dict(self.P, show="Automatic", rest="Nothing")})
        self.assertEqual(new["wires"][-1], {"id": "wtv2", "from": "screen2|out", "to": self.OUT + "|in"})
        self.assertEqual((new["blocks"][:-1], new["wires"][:-1]), (house()["blocks"], house()["wires"]))
        got = self.saved()
        self.assertEqual((got["blocks"][-1], got["wires"][-1]), (new["blocks"][-1], new["wires"][-1]))
        self.assertEqual((got["based_on"]["deployed_at"], params(got, "vol")["gain_db"], len(got["blocks"])), (200.0, -9, len(work["blocks"]) + 1))

    def test_a_hub_that_runs_nothing_yet(self):
        self.dep.design, self.dep.state, self.dep.desired = None, {}, None
        self.dep.add_screen("kitchen", "Kitchen TV", self.P)
        self.assertEqual([b["id"] for b in self.dep.design["blocks"]], ["screen1"])
        self.dep.design, self.dep.state = None, {}
        with open(self.draft, "w") as f:                            # somebody began to draw, and never deployed
            json.dump({"name": "Mine", "blocks": [{"id": "vol", "type": "gain", "params": {}}], "wires": [], "based_on": None}, f)
        self.dep.add_screen("kitchen", "Kitchen TV", self.P)
        self.assertEqual((self.dep.design["name"], [b["id"] for b in self.dep.design["blocks"]]), ("Mine", ["screen1"]))
        self.assertEqual(([b["id"] for b in self.saved()["blocks"]], self.saved()["based_on"]["deployed_at"]), (["vol", "screen1"], 200.0))
        self.dep.design = None
        self.assertRaises(D.DeployError, self.dep.route_picture, "tv2", "mm")

    def test_one_tv_for_a_machine(self):
        with self.assertRaises(D.DeployError) as e:
            self.dep.add_screen("bed", "Another", self.P)
        self.assertIn("bed has a TV in the design already: Bedroom TV", str(e.exception))
        self.assertEqual(self.applied, [])
        work = house()
        work["blocks"].append({"id": "mine", "type": "screen", "label": "Kitchen", "host": "kitchen", "params": {}})
        self.save(work, 100.0)
        self.dep.add_screen("kitchen", "Kitchen TV", self.P)
        self.assertEqual(self.saved()["blocks"], work["blocks"])            # the canvas has its own: left as it is

    def test_where_the_sound_can_go(self):
        b = lambda i, node, **k: dict({"id": i, "label": i, "host": "kitchen", "class": "sink", "live": True, "node": node, "inputs": [1]}, **k)       # noqa: E731
        blocks = [b("usb", "alsa_output.usb-x"), b("tv", "alsa_output.platform-107c701400.hdmi.hdmi-stereo"), b("net", "aes67-tx1"), b("gone", "alsa_output.y", live=False),
                  b("other", "alsa_output.z", host="bed"), b("mic", "alsa_input.q", **{"class": "source"})]
        self.assertEqual([(s["id"], s["hdmi"]) for s in P.sounds(blocks, "kitchen")], [("tv", True), ("usb", False)])


class Power(unittest.TestCase):
    def test_a_choice_turns_the_tv_on_unless_a_cast_has_it(self):
        woke, last = [], {}
        c = Controls.__new__(Controls)
        c.dep = SimpleNamespace(route_picture=lambda b, s: {"ok": True})
        c.screens = SimpleNamespace(wake=woke.append, last=last.get)
        c.route_picture("tv1", None)
        self.assertEqual(woke, [])
        c.route_picture("tv1", "mm")
        last["tv1"] = {"on": V.PHONE, "how": "cast"}
        c.route_picture("tv1", "mm")
        self.assertEqual(woke, ["tv1"])


SOURCE = {"id": "in1", "name": "Media Machine", "kind": "computer", "address": "192.0.2.10", "lines": "1080", "fps": "60", "mbps": 20, "app": "Desktop"}


class Looking(unittest.TestCase):
    """Watch: does the picture get there?"""

    def setUp(self):
        d = tempfile.TemporaryDirectory()
        self.addCleanup(d.cleanup)
        self.drm, self.now, self.st, self.up, self.said = d.name, 100.0, (True, "running"), True, []
        for c, s in (("card1-HDMI-A-1", "disconnected"), ("card1-HDMI-A-2", "connected"), ("card2-DSI-1", "connected")):
            os.mkdir(os.path.join(d.name, c))
            self.plug(c, s)
        bus = SimpleNamespace(playing=set, viewers=lambda: [], run=lambda u, on: "", state=lambda u: self.st)
        self.other = SimpleNamespace(now=None, start=lambda: None)
        follow = {"id": "in2", "name": "Living room TV", "kind": "screen", "address": "192.0.2.9", "sources": [SOURCE]}
        self.make = lambda rest: self.watch(V.Screen(bus, V.AUTO, rest, [SOURCE, follow], follow=lambda a: self.other), bus)

    def plug(self, c, s):
        with open(os.path.join(self.drm, c, "status"), "w") as f:
            f.write(s + "\n")

    def watch(self, scr, bus):
        scr.step()

        def connect(to, timeout):
            if not self.up:
                raise OSError
            return SimpleNamespace(close=lambda: None)
        return V.Watch(scr, bus, lambda *a: self.said.append(a), self.drm, lambda: self.now, connect)

    def look(self, w, later=20):
        self.now += later
        w.look()
        return self.said[-1]

    def test_a_computer(self):
        V.log = lambda *a: None
        w = self.make("in1")
        self.assertEqual(self.look(w), ("in1", True, None))
        self.up = False
        self.assertEqual(self.look(w, 3), ("in1", True, None))      # it is not asked at every look
        self.assertIn("192.0.2.10 does not answer", self.look(w)[2])
        self.up, self.st = True, (True, "auto-restart")
        self.assertIn("keeps stopping", self.look(w)[2])
        self.st = (True, "running")
        self.assertIn("keeps stopping", self.look(w, 3)[2])         # between two tries
        self.assertIsNone(self.look(w)[2])
        self.st = (False, "dead")
        self.assertIn("not set up", self.look(w)[2])
        self.st = None                                              # the desktop session restarts
        self.assertIsNone(self.look(w)[2])
        self.plug("card1-HDMI-A-2", "disconnected")
        self.assertFalse(self.look(w)[1])                           # a panel on DSI is not the TV

    def test_nothing_and_another_tv(self):
        V.log = lambda *a: None
        self.assertEqual(self.look(self.make(V.NOTHING)), (V.NOTHING, True, None))
        w = self.make("in2")
        self.assertIn("machine of Living room TV does not answer", self.look(w)[2])
        self.other.now = {"on": V.JELLYFIN, "how": "cast"}
        self.assertIn("Jellyfin film", self.look(w)[2])
        self.other.now = {"on": "in1", "how": "rest"}
        self.assertIsNone(self.look(w)[2])
        self.up = False
        self.assertIn("192.0.2.10 does not answer", self.look(w)[2])

    def test_it_is_heard_on_the_hub(self):
        said = V.Said(0)
        self.addCleanup(said.close)
        got, more = [], threading.Condition()

        def heard(d):
            with more:
                got.append(copy.deepcopy(d))
                more.notify_all()
        said.say("in1", "rest")
        f = V.Follow("127.0.0.1", said.sock.getsockname()[1], heard)
        f.start()
        self.addCleanup(f.stop)
        with more:
            self.assertTrue(more.wait_for(lambda: len(got) == 1, 5))
        said.report("in2", True, "about a source that is gone")
        said.report("in1", True, "no picture")
        said.report("in1", True, "no picture")
        said.say(V.PHONE, "cast")                                   # the trouble was the other source's
        with more:
            self.assertTrue(more.wait_for(lambda: got[-1]["on"] == V.PHONE, 5))
        self.assertEqual(got[0], {"on": "in1", "how": "rest"})
        self.assertEqual(got[-1], {"on": V.PHONE, "how": "cast", "hdmi": True, "trouble": None})


if __name__ == "__main__":
    unittest.main()
