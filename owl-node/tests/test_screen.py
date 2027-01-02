"""Screen block: what it renders to, one per machine, and when it starts and stops which program."""
import importlib.util, json, os, secrets, shutil, socket, subprocess, sys, tempfile, threading, time, unittest
from types import SimpleNamespace

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from owlnode.dsp import blocks as B, satellite as S, screen as V  # noqa: E402
from owlnode.dsp.compiler import CompileError, compile_design  # noqa: E402
from owlnode.dsp.controls import Controls  # noqa: E402
from test_compiler_senders import FakeInv  # noqa: E402

TYPES = B.load([os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "dsp", "blocks")])
MM, JF, PH = (V.FIXED[s] for s in (V.MEDIA_MACHINE, V.JELLYFIN, V.PHONE))


class FakeBus:
    def __init__(self, playing=False):
        self.left = []                                          # viewers that run already
        self.p, self.did, self.answer = playing, [], ""         # p: False, True = Jellyfin, a set of sources, None = no answer

    def playing(self):
        return {V.JELLYFIN} if self.p is True else self.p if self.p is None else set(self.p or ())

    def viewers(self):
        return self.left

    def run(self, unit, on):
        self.did.append((unit, on))
        return self.answer

    def take(self):
        d, self.did = self.did, []
        return d


class Compile(unittest.TestCase):
    def test_argv_matches_the_program(self):
        bt = TYPES["screen"]
        conf = bt.render_conf(bt.ctx("scr1", "Living room TV", {"show": "Jellyfin", "rest": "Nothing"}))
        argv = json.loads(conf[len(B.CMD_PREFIX):])
        self.assertEqual(argv[3:], ["owlnode.dsp.screen", "--block", "scr1", "--room=Living room TV", "--show", "Jellyfin", "--rest", "Nothing",
                                    "--sources", "[]"])

    def test_choices_agree(self):
        p = TYPES["screen"].params
        self.assertEqual((tuple(p["show"]["options"]), tuple(p["rest"]["options"])), (V.SHOW, V.REST))

    def test_runs_on_a_node(self):
        node = SimpleNamespace(types=TYPES, cfg=SimpleNamespace(name="loud-owl"))
        procs = S.ShareDeployer.render(node, {"scr1": {"type": "screen", "label": "TV", "params": {"phones": False}}})          # what the hub sends while no Nyx cast is wired in
        self.assertIn("owlnode.dsp.screen", procs["scr1"])
        d = compile_design({"blocks": [{"id": "scr1", "type": "screen"}], "wires": []}, FakeInv(), TYPES)
        self.assertEqual(d.procs["scr1"], procs["scr1"].replace("room=TV", "room=Screen"))
        self.assertNotIn("evil", S.ShareDeployer.render(node, {"scr1": {"type": "screen", "params": {"show": "evil.service"}}})["scr1"])

    def test_one_per_machine(self):
        with self.assertRaises(CompileError) as e:
            compile_design({"blocks": [{"id": "a", "type": "screen"}, {"id": "b", "type": "screen"}], "wires": []}, FakeInv(), TYPES)
        self.assertIn("already has a Screen block", str(e.exception))


MACHINE = {"id": "mm", "type": "computer", "label": "Media Machine", "params": {"address": "192.0.2.10"}}
UNIT = "owl-screen-computer@192.0.2.10:1080:60:20:Desktop.service"
SOURCE = {"id": "in1", "name": "Media Machine", "kind": "computer", "address": "192.0.2.10", "lines": "1080", "fps": "60", "mbps": 20, "app": "Desktop"}


def design(*wires, **params):
    return {"blocks": [MACHINE, {"id": "tv", "type": "screen", "params": params}, {"id": "vol", "type": "gain"}, {"id": "cam", "type": "rtsp",
                       "params": {"url": "rtsp://192.0.2.20/1"}}], "wires": [{"id": f"w{i}", "from": a, "to": b} for i, (a, b) in enumerate(wires)]}


class Wires(unittest.TestCase):
    def test_a_computer_is_a_source_of_the_screen_and_its_sound_comes_out(self):
        d = compile_design(design(("mm|picture", "tv|in1"), ("tv|out", "vol|in")), FakeInv(), TYPES)
        argv = json.loads(d.procs["tv"][len(B.CMD_PREFIX):])
        self.assertEqual(json.loads(argv[argv.index("--sources") + 1]), [SOURCE])
        self.assertEqual(d.picture_wires, ["w0"])
        self.assertEqual([(x["src"]["node"], x["src"]["monitor"]) for x in d.links if x["wire"] == "w1"], [("screen", True)])
        self.assertNotIn("mm", d.procs)
        self.assertEqual(d.block_nodes["tv"], [])                   # its sink is the machine's, not made by its process

    def test_a_design_cannot_name_sources_without_wires(self):
        d = compile_design(design(sources=json.dumps([SOURCE])), FakeInv(), TYPES)
        self.assertIn('"--sources", "[]"', d.procs["tv"])

    def test_what_does_not_fit_is_said(self):
        for wires, why in (([("mm|picture", "tv|in1"), ("mm|picture", "tv|in1")], "already has another source"),
                           ([("tv|picture", "tv|in1")], "cannot show itself"),
                           ([("mm|picture", "vol|in")], "video into audio"),
                           ([("vol|out", "tv|in1")], "audio into video")):
            with self.assertRaises(CompileError) as e:
                compile_design(design(*wires), FakeInv(), TYPES)
            self.assertIn(why, str(e.exception))

    def two(self, *wires, **params):
        d = design(*wires, **params)
        d["blocks"].append({"id": "tv2", "type": "screen", "label": "Bedroom TV", "host": "bed"})
        inv = FakeInv()
        inv.cfg = SimpleNamespace(name="hub", ip="192.0.2.1")
        inv.sats = {"bed": SimpleNamespace(url="http://192.0.2.3:8362", ok=True)}
        return compile_design(d, inv, TYPES, strict=False)

    def sources(self, d, bid):
        argv = json.loads((d.procs.get(bid) or S.ShareDeployer.render(SimpleNamespace(types=TYPES, cfg=SimpleNamespace(name="bed")), d.shares["bed"]["blocks"])[bid])
                          [len(B.CMD_PREFIX):])
        return json.loads(argv[argv.index("--sources") + 1])

    def test_a_camera_goes_to_a_screen_without_its_link(self):
        d = self.two(("cam|video", "tv2|in2"))
        self.assertEqual(self.sources(d, "tv2"), [{"id": "in2", "name": TYPES["rtsp"].label, "kind": "stream", "address": "192.0.2.1", "port": 8890,
                                                   "path": "owl-cam-cam", "latency": 200}])
        self.assertNotIn("192.0.2.20", json.dumps(d.shares["bed"]))
        self.assertIn("cam", d.rtsp_video)                          # so the hub relays it
        self.assertEqual(d.raw_patches, {})

    def test_a_screen_goes_to_another_screen(self):
        d = self.two(("mm|picture", "tv|in1"), ("tv|picture", "tv2|in3"))
        self.assertEqual(self.sources(d, "tv2"), [{"id": "in3", "name": "Screen", "kind": "screen", "address": "192.0.2.1", "sources": [SOURCE]}])
        self.assertEqual(d.screens, {"tv": "192.0.2.1", "tv2": "192.0.2.3"})
        for wires in ([("tv|picture", "tv2|in1"), ("tv2|picture", "tv|in1")],):
            with self.assertRaises(CompileError) as e:
                self.two(*wires)
            self.assertIn("shows another screen itself", str(e.exception))

    def test_choices_are_names(self):
        fx = json.load(open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "fixtures", "screen-choices.json")))
        for bid, want in fx["choices"].items():
            b = next(b for b in fx["design"]["blocks"] if b["id"] == bid)
            for param, names in want.items():
                self.assertEqual([list(x) for x in V.choices(fx["design"], TYPES, b, param)], names, (bid, param))

    def test_controls_speak_names_and_keep_inputs(self):
        did = []
        dep = SimpleNamespace(design=design(("mm|picture", "tv|in1")), state={}, types=TYPES, desired=None, on_change=None,
                              set_param=lambda b, p, v, source=None: did.append((b, p, v)) or {"ok": True})
        c = Controls(dep, TYPES, SimpleNamespace(nmos={}, error=None), SimpleNamespace(node_id="n", name="hub"))
        got = c.resolve("tv.rest")
        self.assertEqual((got["value"], got["options"]), ("Media Machine", ["Media Machine", "Nothing"]))
        for v in ("Media Machine", "in1"):
            c.set("tv.show", v)
        self.assertEqual(did, [("tv", "show", "in1")] * 2)

    def test_palette_hides_what_the_compiler_fills_in(self):
        p = TYPES["screen"].palette()
        self.assertNotIn("sources", p["params"])
        self.assertNotIn("sources", p["defaults"])

    def test_unit_takes_only_plain_sources(self):
        self.assertEqual(V.unit(SOURCE), UNIT)
        name = V.unit(dict(SOURCE, address="my-desk", app="Big Picture (tv)"))
        self.assertEqual(name, r"owl-screen-computer@my\x2ddesk:1080:60:20:Big\x20Picture\x20\x28tv\x29.service")
        if shutil.which("systemd-escape"):
            self.assertEqual(subprocess.run(["systemd-escape", "-u", "--template=owl-screen-computer@.service", name], capture_output=True, text=True)
                             .stdout.strip(), "my-desk:1080:60:20:Big Picture (tv)")
        for bad in ({"address": ""}, {"address": "a/../b"}, {"address": "-x"}, {"address": "a\n"}, {"app": "x;y"}, {"app": "--x"}, {"lines": "9"}, {"mbps": 0}):
            with self.assertRaises(ValueError):
                V.unit(dict(SOURCE, **bad))

    def test_the_camera_viewer_takes_only_the_hubs_relay(self):
        cam = {"id": "in2", "name": "Door", "kind": "stream", "address": "192.0.2.1", "port": 8890, "path": "owl-cam-door", "latency": 200}
        self.assertEqual(V.unit(cam), r"owl-screen-stream@192.0.2.1:8890:owl\x2dcam\x2ddoor:200.service")
        self.assertTrue(V.unit(cam, popup=True).startswith("owl-screen-popup@"))
        for bad in ({"path": "other"}, {"path": "owl-cam-a&x=1"}, {"address": "a b"}, {"latency": 1}, {"port": 0}):
            with self.assertRaises(ValueError):
                V.unit(dict(cam, **bad))
        sh = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "screen", "owl-screen-stream")
        for bad in (["screen", ""], ["else", "h:1:owl-cam-a:200"], ["screen", "h:1:cam:200"], ["popup", "h:1:owl-cam-a&b:200"], ["screen", "-h:1:owl-cam-a:200"]):
            self.assertEqual(subprocess.run(["bash", sh, *bad], capture_output=True).returncode, 2, bad)

    def test_the_launcher_refuses_what_unit_refuses(self):
        sh = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "screen", "owl-screen-computer")
        for bad in ("", "a;b:1080:60:20:Desktop", "-x:1080:60:20:Desktop", "h:1:60:20:Desktop", "h:1080:60:20:--quit", "h:1080:60:20:$(id)"):
            self.assertEqual(subprocess.run(["bash", sh, bad], capture_output=True).returncode, 2, bad)

    def test_the_launcher_runs_moonlight_and_ends_it_when_the_stream_drops(self):
        sh = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "screen", "owl-screen-computer")
        with tempfile.TemporaryDirectory() as d:
            for name, body in (("timeout", "exit 0"), ("moonlight-qt", 'echo "$$ $*" >"$OUT"; echo "Connection terminated: -1"; exec sleep 60')):
                with open(os.path.join(d, name), "w") as f:
                    f.write("#!/bin/bash\n" + body + "\n")
                os.chmod(os.path.join(d, name), 0o755)
            out, t = os.path.join(d, "out"), time.monotonic()
            subprocess.run(["bash", sh, "192.0.2.10:1080:60:20:Big Picture"], env=dict(os.environ, PATH=d + ":" + os.environ["PATH"], OUT=out), capture_output=True, timeout=20)
            pid, args = open(out).read().strip().split(" ", 1)
            self.assertEqual(args, "stream --1080 --fps 60 --bitrate 20000 --video-codec HEVC --video-decoder hardware --display-mode fullscreen "
                                   "--audio-config stereo --no-mute-on-focus-loss --keep-awake 192.0.2.10 Big Picture")
            self.assertLess(time.monotonic() - t, 10)
            time.sleep(0.2)
            state = open(f"/proc/{pid}/stat").read().split()[2] if os.path.exists(f"/proc/{pid}/stat") else "Z"
            self.assertEqual(state, "Z")                            # gone, or waiting for a parent that a container lacks


class Switching(unittest.TestCase):
    def setUp(self):
        self.now = 100.0
        V.log = lambda *a: None

    def screen(self, show=V.AUTO, rest=V.MEDIA_MACHINE, playing=False):
        self.bus = FakeBus(playing)
        s = V.Screen(self.bus, show, rest, clock=lambda: self.now)
        s.step()
        return s

    def test_jellyfin_takes_over_and_gives_back(self):
        s = self.screen()
        self.assertCountEqual(self.bus.take(), [(MM, True), (JF, True), (PH, True)])
        self.bus.p = True
        s.step()
        s.step()
        self.assertEqual(self.bus.take(), [(MM, False)])            # once, not at every look
        self.bus.p = False
        s.step()
        self.assertEqual(self.bus.take(), [])                       # the next episode may be about to start
        self.now += V.HOLD_S[V.JELLYFIN] + 0.1
        s.step()
        self.assertEqual(self.bus.take(), [(MM, True)])

    def test_next_episode_does_not_flash_the_media_machine(self):
        s = self.screen(playing=True)
        self.bus.take()
        for p in (False, True):
            self.bus.p = p
            self.now += V.HOLD_S[V.JELLYFIN] / 2
            s.step()
        self.assertEqual(self.bus.take(), [])

    def test_restart_in_the_middle_of_a_film(self):
        self.screen(playing=True)
        self.assertCountEqual(self.bus.take(), [(MM, False), (JF, True), (PH, True)])

    def test_the_phone_takes_over_and_gives_back(self):
        s = self.screen()
        self.bus.take()
        self.bus.p = {V.PHONE}
        s.step()
        self.assertEqual(self.bus.take(), [(MM, False)])
        self.bus.p = False
        self.now += V.HOLD_S[V.PHONE] + 0.1
        s.step()
        self.assertEqual(self.bus.take(), [(MM, True)])

    def test_the_latest_wins_and_the_other_is_ended(self):
        for first, second in ((V.JELLYFIN, V.PHONE), (V.PHONE, V.JELLYFIN)):
            s = self.screen(playing={first})
            self.bus.take()
            self.bus.p = {first, second}
            s.step()
            s.step()
            self.assertEqual(self.bus.take(), [(V.FIXED[first], False)])
            self.bus.p = {second}                                   # it has stopped: phones must find it again
            s.step()
            self.assertEqual(self.bus.take(), [(V.FIXED[first], True)])
            self.assertEqual(s.said, second)

    def test_a_chosen_source_is_the_only_one(self):
        for show, on in ((V.MEDIA_MACHINE, MM), (V.JELLYFIN, JF), (V.PHONE, PH), (V.NOTHING, None)):
            self.screen(show)
            self.assertEqual(self.bus.did[-1][1], on is not None)   # stops come first
            self.assertEqual({u for u, o in self.bus.take() if o}, {on} - {None})

    def wired(self, show=V.AUTO, rest="in1", left=(), **kw):
        self.bus = FakeBus()
        self.bus.left = list(left)
        s = V.Screen(self.bus, show, rest, [SOURCE], clock=lambda: self.now, **kw)
        s.step()
        return s

    def test_a_wired_computer_rests_there_and_gives_way(self):
        s = self.wired()
        self.assertEqual({u for u, on in self.bus.did if on}, {UNIT, JF, PH})
        self.assertIn((MM, False), self.bus.take())                 # the launcher from before the wires never runs beside it
        self.assertEqual(s.said, "in1")
        self.bus.p = {V.PHONE}
        s.step()
        self.assertEqual(self.bus.take(), [(UNIT, False)])
        self.bus.p = False
        self.now += V.HOLD_S[V.PHONE] + 0.1
        s.step()
        self.assertEqual(self.bus.take(), [(UNIT, True)])

    def test_a_wired_computer_by_choice(self):
        self.wired(show="in1", rest=V.NOTHING)
        self.assertEqual([u for u, on in self.bus.did if on], [UNIT])

    def test_an_unwired_viewer_is_stopped_and_the_current_one_left(self):
        old = UNIT.replace(".10:", ".11:")
        s = self.wired(left=[old, UNIT])
        self.assertEqual(self.bus.did[0], (old, False))
        self.assertNotIn((UNIT, False), self.bus.take())
        s.step()
        self.assertEqual(self.bus.take(), [])

    def test_casting_can_be_turned_off(self):
        self.wired(phones=False)
        self.assertEqual({u for u, on in self.bus.did if on}, {UNIT, JF})

    def test_nothing_to_rest_on(self):
        self.screen(rest=V.NOTHING)
        self.assertCountEqual(self.bus.take(), [(MM, False), (JF, True), (PH, True)])

    def test_silent_bus_changes_nothing(self):
        s = self.screen()
        self.bus.take()
        self.bus.p = None                                           # the desktop session restarts
        self.now += 60
        s.step()
        self.assertEqual(self.bus.take(), [])

    def test_unanswered_start_is_tried_again(self):
        self.bus = FakeBus()
        self.bus.answer = None
        s = V.Screen(self.bus, V.MEDIA_MACHINE, V.NOTHING, clock=lambda: self.now)
        s.step()
        self.bus.answer = ""
        self.bus.take()
        s.step()
        self.assertCountEqual(self.bus.take(), [(MM, True), (JF, False), (PH, False)])

    def test_missing_program_is_said_once(self):
        said = []
        V.log = lambda *a: said.append(" ".join(a))
        self.bus = FakeBus()
        self.bus.answer = "NoSuchUnit"
        s = V.Screen(self.bus, V.MEDIA_MACHINE, V.NOTHING, clock=lambda: self.now)
        s.step()
        s.step()
        self.assertEqual(sum("not set up" in x for x in said), 1)


CAM = {"id": "in2", "name": "Door", "kind": "stream", "address": "192.0.2.1", "port": 8890, "path": "owl-cam-door", "latency": 200}


class PopUp(unittest.TestCase):
    def setUp(self):
        V.log = lambda *a: None
        d = tempfile.TemporaryDirectory()
        self.addCleanup(d.cleanup)
        self.file, self.now, self.bus = os.path.join(d.name, "ask"), 100.0, FakeBus()

    def screen(self, **kw):
        s = V.Screen(self.bus, kw.pop("show", V.AUTO), "in1", [SOURCE, CAM], popup=("in2", 20, self.file), clock=lambda: self.now, **kw)
        s.step()
        self.bus.take()
        return s

    def ask(self, s):
        open(self.file, "w").close()
        s.step()

    def test_it_comes_over_what_is_on_and_goes(self):
        s, u = self.screen(), V.unit(CAM, popup=True)
        self.ask(s)
        self.assertEqual(self.bus.take(), [(u, True)])              # what is on stays on
        self.assertFalse(os.path.exists(self.file))
        self.now += 15
        self.ask(s)                                                 # rung again: longer, not twice
        self.now += 15
        s.step()
        self.assertEqual(self.bus.take(), [])
        self.now += 6
        s.step()
        s.step()
        self.assertEqual(self.bus.take(), [(u, False)])

    def test_not_over_itself(self):
        s = self.screen(show="in2")
        self.ask(s)
        self.assertEqual(self.bus.take(), [])

    def test_only_a_block_may_be_asked(self):
        for bad in ("../x", "", "a/b"):
            with self.assertRaises(ValueError):
                V.popup_file(bad)


class Mirror(unittest.TestCase):
    """A Screen that shows what another one shows."""

    def setUp(self):
        V.log = lambda *a: None
        self.bus, self.now = FakeBus(), 100.0
        self.other = SimpleNamespace(now=None, start=lambda: None)

    def screen(self, **kw):
        src = {"id": "in3", "name": "Living room TV", "kind": "screen", "address": "192.0.2.9", "sources": [SOURCE, CAM]}
        s = V.Screen(self.bus, V.AUTO, "in3", [src], clock=lambda: self.now, follow=lambda address: self.other, **kw)
        s.step()
        self.bus.take()
        return s

    def test_it_follows(self):
        s, relay = self.screen(), "owl-screen-relay@192.0.2.9.service"
        for on, did in (("in1", [(UNIT, True)]), (V.PHONE, [(UNIT, False), (relay, True)]), (V.JELLYFIN, [(relay, False)]), ("in2", [(V.unit(CAM), True)])):
            self.other.now = {"on": on, "how": "rest"}
            s.step()
            s.step()
            self.assertEqual(self.bus.take(), did, on)
        self.bus.p = {V.PHONE}                                      # a phone casts to this one itself
        s.step()
        self.assertEqual(self.bus.take(), [(V.unit(CAM), False)])

    def test_what_is_on_is_said_and_heard(self):
        said = V.Said(0)
        self.addCleanup(said.close)
        got, more = [], threading.Event()
        f = V.Follow("127.0.0.1", said.sock.getsockname()[1], lambda d: (got.append(d), more.set()))
        said.say("in1", "rest")
        f.start()
        self.addCleanup(f.stop)
        self.assertTrue(more.wait(5))
        more.clear()
        said.say(V.PHONE, "cast")
        self.assertTrue(more.wait(5))
        self.assertEqual(got, [{"on": "in1", "how": "rest"}, {"on": V.PHONE, "how": "cast"}])


class PhonePicture(unittest.TestCase):
    """owl-node/screen/phone.py with a stand-in for mpv."""

    @classmethod
    def setUpClass(cls):
        spec = importlib.util.spec_from_file_location("phone", os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "screen", "phone.py"))
        cls.m = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(cls.m)
        cls.m.log = lambda *a: None

    def setUp(self):
        self.key, self.on, self.out = secrets.token_bytes(32), [], tempfile.NamedTemporaryFile()
        self.addCleanup(self.out.close)
        srv = socket.create_server(("127.0.0.1", 0))
        self.addCleanup(srv.close)
        self.port = srv.getsockname()[1]
        play = lambda ipc: subprocess.Popen(["tee", "-a", self.out.name], stdin=subprocess.PIPE, stdout=subprocess.DEVNULL, bufsize=0)  # noqa: E731
        self.server = self.m.Server(srv, "/nonexistent", self.on.append, key=lambda: self.key, player=play)
        threading.Thread(target=self.serve, daemon=True).start()

    def serve(self):
        try:
            self.server.serve()
        except OSError:
            pass                                                    # the test is over

    def phone(self, key=None):
        s = socket.create_connection(("127.0.0.1", self.port), 5)
        self.addCleanup(s.close)
        f = s.makefile("rb")
        n = f.readline().split()[1].decode()
        s.sendall(f"SHOW hevc {'a' * 32} {self.m.proof(key or self.key, 'phone', n, 'a' * 32)}\n".encode())
        return s, f, f.readline().split(), n

    def send(self, s, kind, us, data):
        s.sendall(self.m.HEAD.pack(kind, us, len(data)) + data)

    def until(self, what):
        end = time.monotonic() + 5
        while not what() and time.monotonic() < end:
            time.sleep(0.01)
        self.assertTrue(what())

    def shown(self):
        return open(self.out.name, "rb").read()

    def test_a_wrong_key_shows_nothing(self):
        _, _, said, _ = self.phone(secrets.token_bytes(32))
        self.assertEqual((said, self.on), ([b"DENY"], []))

    def test_pictures_begin_with_a_whole_one_and_arrive_whole(self):
        s, f, said, n = self.phone()
        self.assertEqual(said, [b"OK", self.m.proof(self.key, "node", "a" * 32, n).encode()])
        big = b"k" * 300_000                                        # more than the pipe holds
        self.send(s, b"C", 0, b"setup")
        self.send(s, b"P", 0, b"early")
        self.send(s, b"K", 16_000, big)
        self.send(s, b"P", 33_000, b"next")
        c = self.m.CLOSE
        self.until(lambda: self.shown() == b"setup" + big + c + b"next" + c)
        self.assertEqual(self.on, [True])
        f.close()
        s.close()
        self.until(lambda: self.on == [True, False])

    def test_the_newest_phone_is_shown_and_the_other_told(self):
        _, f, _, _ = self.phone()
        self.phone()
        self.assertEqual(f.readline(), b"BYE\n")
        self.until(lambda: self.on == [True, True])
        self.server.bye()

    def test_late_pictures_are_left_out(self):
        s, f, _, _ = self.phone()
        self.send(s, b"K", 10_000_000, b"one")
        self.send(s, b"K", 9_000_000, b"late")                      # should have been shown a second ago
        self.assertEqual(f.readline(), b"KEY\n")
        self.send(s, b"P", 10_100_000, b"needs it")
        self.send(s, b"K", 10_200_000, b"fresh")
        self.until(lambda: self.shown().endswith(b"fresh" + self.m.CLOSE))
        self.assertNotIn(b"needs it", self.shown())

    def test_it_starts_afresh_once_the_viewer_is_up(self):
        self.addCleanup(setattr, self.m, "SETTLE_S", self.m.SETTLE_S)
        self.m.SETTLE_S = 0.1
        s, f, _, _ = self.phone()
        for i in range(30):                                         # a picture every 10 ms
            self.send(s, b"K", i * 10_000, b"x")
            time.sleep(0.01)
        self.assertEqual(f.readline(), b"KEY\n")
        self.send(s, b"K", 700_000, b"end")
        self.until(lambda: self.shown().endswith(b"end" + self.m.CLOSE))
        self.assertTrue(self.server.now.settled)

    def test_another_screen_watches_the_same_phone(self):
        s, *_ = self.phone()
        self.send(s, b"C", 0, b"setup")
        self.send(s, b"K", 0, b"one")
        self.until(lambda: self.server.now and self.server.now.shown)
        there = tempfile.NamedTemporaryFile()
        self.addCleanup(there.close)
        play = lambda ipc: subprocess.Popen(["tee", "-a", there.name], stdin=subprocess.PIPE, stdout=subprocess.DEVNULL, bufsize=0)  # noqa: E731
        with self.assertRaises(self.m.Denied):
            self.m.follow("127.0.0.1", "/nonexistent", lambda: secrets.token_bytes(32), play, self.port)
        t = threading.Thread(target=self.m.follow, args=("127.0.0.1", "/nonexistent", lambda: self.key, play, self.port), daemon=True)
        t.start()
        self.until(lambda: self.server.watchers)
        self.send(s, b"P", 20000, b"needs the one before")
        self.send(s, b"K", 40000, b"two")
        self.until(lambda: b"setuptwo" in open(there.name, "rb").read())
        self.assertNotIn(b"needs", open(there.name, "rb").read())
        s.shutdown(socket.SHUT_RDWR)
        self.until(lambda: self.server.now is None)
        self.until(lambda: not self.server.watchers)                # the phone stopped: the other screen is let go
        t.join(5)
        self.assertFalse(t.is_alive())

    def test_the_clock_ignores_slow_packets_and_follows_drift(self):
        c = self.m.Clock(0.1)
        self.assertAlmostEqual(c.due(5, 1000), 1000.1)
        self.assertAlmostEqual(c.due(6, 1001.3), 1001.1)            # came 0.3 s late, is shown on time
        for t in range(7, 30):
            due = c.due(t, 995 + t + 0.05)                          # this machine's clock has moved on a little
        self.assertAlmostEqual(due, 995 + 29 + 0.05 + 0.1)


if __name__ == "__main__":
    unittest.main()
