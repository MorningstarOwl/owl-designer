"""Phone cast: the block runs on the hub or on a node (rendered there, like every block), the greeting proves the key both
ways, sound reaches the FIFO in whole frames, the newest phone plays. The last class runs the whole process against a real
PipeWire (skipped without one)."""
import array, json, math, os, shutil, socket, subprocess, sys, tempfile, threading, time, unittest
from types import SimpleNamespace

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from owlnode.dsp import blocks as B, cast_audio as C, satellite as S  # noqa: E402
from owlnode.dsp.compiler import CompileError, compile_design  # noqa: E402
from test_compiler_senders import FakeInv  # noqa: E402

ROOT = os.path.normpath(os.path.join(os.path.dirname(__file__), ".."))
TYPES = B.load([os.path.join(ROOT, "dsp", "blocks")])
KEY = bytes(range(32))


def compile_(blocks, wires=()):
    d = {"name": "t", "blocks": blocks, "wires": [{"id": f"w{i}", "from": f, "to": t} for i, (f, t) in enumerate(wires)]}
    return compile_design(d, FakeInv(), TYPES, hub="hub")


def argv(conf):
    return json.loads(conf[len(B.CMD_PREFIX):])


def call(port, key=KEY, name="CAST"):
    """What the phone does. -> (socket, whether the node proved the key)"""
    s = socket.create_connection(("127.0.0.1", port), timeout=5)
    unittest.addModuleCleanup(s.close)
    f = s.makefile("rb", buffering=0)
    hello, theirs = f.readline().decode().split()
    assert hello == "OWLCAST1"
    mine = "ab" * 16
    s.sendall(f"{name} {mine} {C.proof(key, 'phone', theirs, mine)}\n".encode())
    return s, f.readline().decode().strip() == "OK " + C.proof(key, "node", mine, theirs)


class Compile(unittest.TestCase):
    def test_on_a_node_the_hub_and_the_node_agree(self):
        d = compile_([{"id": "cast1", "type": "cast", "host": "kitchen", "params": {"room": "Kitchen"}},
                      {"id": "vol", "type": "gain", "host": "kitchen"}], [("cast1|out", "vol|in")])
        sh = d.shares["kitchen"]
        self.assertEqual(sh["block_nodes"]["cast1"], ["owl-cast1-out"])
        self.assertIn("--room=Kitchen", argv(sh["procs"]["cast1"]))
        self.assertEqual([l["src"]["node"] for l in sh["links"]], ["owl-cast1-out"])
        self.assertNotIn("cast1", d.procs)
        node = object.__new__(S.ShareDeployer)
        node.types, node.cfg = TYPES, SimpleNamespace(name="kitchen")
        self.assertEqual(node.checked(sh)["digest"], S.share_digest(sh))        # or the hub would push it for ever

    def test_on_the_hub(self):
        d = compile_([{"id": "cast1", "type": "cast", "label": "Den"}])
        self.assertIn("--room=Den", argv(d.procs["cast1"]))                     # no name given: the label
        self.assertFalse(TYPES["cast"].palette()["hub_only"])

    def test_ports(self):
        two = [{"id": "a", "type": "cast", "host": "kitchen"}, {"id": "b", "type": "cast", "host": "kitchen"}]
        with self.assertRaises(CompileError) as e:
            compile_(two)
        self.assertIn("already the port of Phone cast a", str(e.exception))
        two[1]["host"] = "bedroom"
        compile_(two)                                                           # another machine: no clash

    def test_other_engines_still_stay_on_the_hub(self):
        node = object.__new__(S.ShareDeployer)
        node.types, node.cfg = TYPES, SimpleNamespace(name="kitchen")
        with self.assertRaises(ValueError):
            node.render({"p": {"type": "nyx-phone", "params": {}}})


class Serve(unittest.TestCase):
    def setUp(self):
        self.rfd, self.wfd = os.pipe()
        os.set_blocking(self.wfd, False)
        self.srv = socket.create_server(("127.0.0.1", 0))
        self.port = self.srv.getsockname()[1]
        self.key = KEY
        self.server = C.Server(self.srv, self.wfd, key=lambda: self.key)
        threading.Thread(target=self.quiet, daemon=True).start()
        self.addCleanup(self.srv.close)

    def quiet(self):
        try:
            self.server.serve()
        except OSError:
            pass                                        # the test closed the socket

    def got(self, n):
        out = b""
        while len(out) < n:
            out += os.read(self.rfd, n - len(out))
        return out

    def test_sound_goes_through_in_whole_frames(self):
        s, ok = call(self.port)
        self.assertTrue(ok)
        data = bytes(range(256)) * 40
        for at in range(0, len(data), 7):               # never a whole frame at a time
            s.sendall(data[at:at + 7])
        self.assertEqual(self.got(len(data)), data)
        s.close()

    def test_wrong_or_missing_key(self):
        for theirs in (bytes(32), None):
            self.key = KEY if theirs else None
            s, ok = call(self.port, key=theirs or KEY)
            self.assertFalse(ok)
            self.assertIsNone(self.server.playing)
            s.close()
        self.key = KEY
        s, ok = call(self.port, name="PLAY")
        self.assertFalse(ok)

    def test_the_newest_phone_plays(self):
        a, _ = call(self.port)
        a.sendall(b"\1" * 400)
        self.assertEqual(self.got(400), b"\1" * 400)
        b, ok = call(self.port)
        self.assertTrue(ok)
        b.sendall(b"\2" * 400)
        self.assertEqual(self.got(400), b"\2" * 400)
        a.settimeout(3)
        a.sendall(b"\1" * 40000)                        # still sending when it loses its place
        self.assertEqual(a.recv(9), b"BYE\n")           # and it is told
        # a wrong key does not take the room
        call(self.port, key=bytes(32))[0].close()
        b.sendall(b"\3" * 400)
        self.assertEqual(self.got(400), b"\3" * 400)

    def test_a_graph_that_does_not_read_costs_sound_not_the_connection(self):
        s, _ = call(self.port)
        s.settimeout(5)
        s.sendall(b"\0" * 2_000_000)                    # far more than the pipe holds: would hang if a write waited
        s.close()

    def test_the_greeting_has_a_deadline(self):
        a, b = socket.socketpair()
        with self.assertRaises((C.Denied, TimeoutError)):
            a.sendall(b"CAST")
            C.read_line(b, time.monotonic() + 0.2)

    def test_key_file(self):
        with tempfile.TemporaryDirectory() as d:
            p = os.path.join(d, "k")
            self.assertIsNone(C.read_key(p))
            for text, want in ((KEY.hex() + "\n", KEY), ("short", None)):
                with open(p, "w") as f:
                    f.write(text)
                self.assertEqual(C.read_key(p), want)


RUNTIME = os.environ.get("XDG_RUNTIME_DIR") or os.environ.get("PIPEWIRE_RUNTIME_DIR") or ""


@unittest.skipUnless(shutil.which("pw-record") and os.path.exists(os.path.join(RUNTIME, "pipewire-0")), "no PipeWire daemon")
class Live(unittest.TestCase):
    def test_a_tone_comes_out_of_the_node_whole(self):
        d = tempfile.mkdtemp(prefix="owl-cast-")
        self.addCleanup(shutil.rmtree, d)
        with open(os.path.join(d, "key"), "w") as f:
            f.write(KEY.hex())
        with socket.create_server(("127.0.0.1", 0)) as s:
            port = s.getsockname()[1]
        run = f"import sys;from owlnode.dsp import cast_audio as C;C.read_key.__defaults__=({os.path.join(d, 'key')!r},);sys.exit(C.main())"
        p = subprocess.Popen([sys.executable, "-c", run, "--node", "owl-tcast-out", "--block", "tcast", "--room", "Test", "--port", str(port)],
                             cwd=ROOT, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        self.addCleanup(p.wait, 10)
        self.addCleanup(p.terminate)
        for _ in range(100):
            try:
                s, ok = call(port)
                break
            except OSError:
                time.sleep(0.1)
        self.assertTrue(ok)
        # a phone whose clock runs 0.05% fast, sending 20 ms at a time
        tone = array.array("h", (int(8000 * math.sin(2 * math.pi * 480 * (n // 2) / 48000)) for n in range(96000))).tobytes()
        stop = threading.Event()

        def phone():
            t0, n = time.monotonic(), 0
            while not stop.is_set():
                at = n * 3840 % len(tone)
                s.sendall(tone[at:at + 3840])
                n += 1
                time.sleep(max(0, t0 + n * 0.02 / 1.0005 - time.monotonic()))

        t = threading.Thread(target=phone, daemon=True)
        t.start()
        time.sleep(1.5)
        wav = os.path.join(d, "out.wav")                # (not --raw: Ubuntu 24.04's pw-record doesn't know it)
        r = subprocess.Popen(["pw-record", "--target", "owl-tcast-out", "--rate", "48000", "--channels", "2", "--format", "s16", wav])
        time.sleep(7)
        r.terminate()
        r.wait(5)
        stop.set()
        t.join()
        s.close()
        with open(wav, "rb") as f:
            got = f.read()
        pcm = array.array("h", got[got.index(b"data") + 8:][: 2 * 2 * 48000 * 6])
        left = pcm[0::2][48000 * 3:]                    # past the tunnel's settling
        self.assertGreater(len(left), 48000)
        self.assertGreater(max(left), 7500)
        # an underrun, a lost chunk or swapped bytes breaks the sine: no step between samples may exceed the tone's own
        steepest = 8000 * 2 * math.pi * 480 / 48000
        self.assertLess(max(abs(a - b) for a, b in zip(left, left[1:])), steepest * 1.3)


if __name__ == "__main__":
    unittest.main()
