"""A machine that joins by itself (join.py): the designer's one-time pass, the script and the package behind its line, and
the hub pairing the machine with a key of its own. Real hub and node handlers; no PipeWire, no Docker."""
import io, json, os, re, subprocess, sys, tarfile, threading, unittest, urllib.error, urllib.request
from http.server import ThreadingHTTPServer
from types import SimpleNamespace
from unittest import mock

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
from _owltmp import isolate  # noqa: E402
from owlnode import VERSION, config  # noqa: E402
from owlnode.dsp import auth, join  # noqa: E402
from owlnode.dsp import nodes as NB  # noqa: E402


class Passes(unittest.TestCase):
    def setUp(self):
        self.t = 1000.0
        self.j = join.Joins(now=lambda: self.t)

    def test_for_one_machine(self):
        pw, e = self.j.make()
        self.assertRegex(pw, r"^[2-9A-HJ-NP-Z]{4}(-[2-9A-HJ-NP-Z]{4}){2}$")
        self.assertNotIn(pw, json.dumps([e, self.j.listing()]))             # the designer's poll never shows it
        self.j.note(pw, state="installing", step="x")
        self.j.join(pw, lambda: {"host": "kitchen", "label": "Kitchen"})
        self.assertEqual([(x["state"], x["host"], x["label"]) for x in self.j.listing()], [("joined", "kitchen", "Kitchen")])
        for again in (lambda: self.j.check(pw), lambda: self.j.note(pw, step="y"), lambda: self.j.join(pw, dict)):
            self.assertRaises(join.JoinError, again)

    def test_a_failed_try_leaves_it_usable(self):
        pw, _ = self.j.make()

        def no():
            raise NB.NodeError("wrong pairing code")
        self.assertRaises(NB.NodeError, self.j.join, pw, no)
        self.assertEqual(self.j.listing()[0]["state"], "failed")
        self.assertEqual(self.j.join(pw, lambda: {"host": "k"})["host"], "k")

    def test_two_machines_at_once(self):
        pw, _ = self.j.make()

        def slow():
            self.assertRaises(join.JoinError, self.j.join, pw, dict)         # the second one, while the first is at it
            return {"host": "k"}
        self.j.join(pw, slow)

    def test_it_runs_out_but_not_under_a_machine_at_work(self):
        pw, _ = self.j.make()
        self.t += join.TTL_S - 10
        self.j.note(pw, state="installing")
        self.t += 60
        self.j.check(pw)
        self.t += join.TTL_S
        self.assertRaises(join.JoinError, self.j.check, pw)
        self.assertEqual(self.j.listing(), [])

    def test_a_handful_at_most(self):
        pws = []
        for _ in range(join.MAX_PASSES + 1):
            self.t += 1
            pws.append(self.j.make()[0])
        self.assertRaises(join.JoinError, self.j.check, pws[0])
        for pw in pws[1:]:
            self.j.check(pw)
        for bad in ("", None, "AAAA-AAAA-AAAA", pws[1].lower(), "é"):
            self.assertRaises(join.JoinError, self.j.check, bad)


class Names(unittest.TestCase):
    def test_free_name(self):
        f = lambda want, nodes, at="192.0.2.30": join.free_name(want, at, "hub", nodes)       # noqa: E731
        self.assertEqual(f("raspberrypi", {}), "raspberrypi")
        self.assertEqual(f("raspberrypi", {"raspberrypi": ("192.0.2.20", True)}), "raspberrypi-2")
        self.assertEqual(f("raspberrypi", {"raspberrypi": ("192.0.2.20", True), "raspberrypi-2": ("192.0.2.21", True)}), "raspberrypi-3")
        self.assertEqual(f("raspberrypi", {"raspberrypi": ("192.0.2.20", False)}), "raspberrypi")      # silent: that machine, set up afresh
        self.assertEqual(f("raspberrypi", {"raspberrypi": ("192.0.2.30", True)}), "raspberrypi")       # itself
        self.assertEqual(f("hub", {}), "hub-2")
        self.assertEqual(f("$(reboot) x", {}), "reboot-x")
        self.assertEqual(f("", {}), "machine")
        for n in ("a" * 99, "..", "-x"):
            self.assertRegex(f(n, {}), r"^[A-Za-z0-9][A-Za-z0-9_-]{0,62}$")


class Kit(unittest.TestCase):
    def test_the_script(self):
        s = join.script("http://192.0.2.10:8361", "ABCD-EFGH-JKLM")
        self.assertNotRegex(s, r"@[A-Z]+@")
        self.assertIn('HUB="http://192.0.2.10:8361" PASS="ABCD-EFGH-JKLM"', s)
        self.assertEqual(subprocess.run(["bash", "-n"], input=s.encode()).returncode, 0)
        self.assertEqual(s.rstrip().splitlines()[-1], 'main "$@"')          # a download that breaks off runs nothing
        self.assertRaises(join.JoinError, join.script, 'http://x"; reboot; "', "ABCD")
        r = subprocess.run(["bash"], input=join.refusal("it's $(reboot) `x` gone").encode(), capture_output=True)
        self.assertEqual((r.returncode, r.stderr.decode()), (1, "owl: its (reboot) x gone\n"))

    def test_what_is_in_it(self):
        with tarfile.open(fileobj=io.BytesIO(join.kit())) as t:
            names = t.getnames()
            docker, inst = (t.extractfile(n).read().decode() for n in ("Dockerfile", "install.sh"))
            self.assertTrue(all(m.isfile() or m.isdir() for m in t.getmembers()))
        for n in ("owlnode/dsp/join.py", "owlnode/web/designer.html", "dsp/blocks/screen.yaml", "docker-compose.yml", "host/owl-node-netwatch.py",
                  "ptp/ptp4l-backup.cfg", "kit/join.sh"):
            self.assertIn(n, names)
        self.assertFalse([n for n in names if "__pycache__" in n or n.startswith(("/", "..", "tests"))])
        for src in re.findall(r"^COPY (.+) \S+$", docker, re.M):            # everything its Dockerfile takes is there
            for f in src.split():
                self.assertIn(f, names)
        for f in re.findall(r'"\$HERE/([^"$]+)"', inst):                    # and everything install.sh reads
            self.assertTrue(f in names, f)
        self.assertIn(f"IMAGE=owl-node:{VERSION} ", inst)                   # the tag join.sh gives the image it makes

    def test_the_image_holds_the_same_kit(self):
        here = os.path.join(os.path.dirname(__file__), "..")
        pick = lambda f: [x for x in open(os.path.join(here, f)).read().splitlines() if "/opt/owl-node/kit" in x and x.startswith("COPY")]  # noqa: E731
        self.assertTrue(pick("Dockerfile"))
        self.assertEqual(pick("Dockerfile"), pick("kit/join.Dockerfile"))
        for f in join.FILES:
            self.assertIn(f, " ".join(pick("Dockerfile")))


class Installer(unittest.TestCase):
    @unittest.skipIf(os.path.exists("/etc/owl-node/node.yaml"), "owl-node is installed here")
    def test_a_machine_that_never_had_owl(self):
        """It used to end without a word there: reading the last install's node.yaml, and then the default route, is
        allowed to find nothing. How far it gets depends on this machine; that it says why it stops does not."""
        sh = os.path.join(os.path.dirname(__file__), "..", "install.sh")
        r = subprocess.run(["bash", sh, "--node", "--dry-run", "--no-build"], stdin=subprocess.DEVNULL, capture_output=True, text=True, timeout=60)
        self.assertNotIn("install.sh stopped at line", r.stderr)
        self.assertTrue(r.returncode == 0 or r.stderr.strip(), "it stopped without a word")


class Node:
    def __init__(self, name):
        self.cfg = SimpleNamespace(name=name, label=name.title(), area="", roles=["agent", "audio", "dsp"], registries=[])

    def status(self):
        return {"mode": "satellite", "host": self.cfg.name, "version": VERSION}


class Joining(unittest.TestCase):
    """The hub's handler and a node's, each with a state directory of its own in turn (auth.py resolves paths per call)."""

    def setUp(self):
        isolate(self)
        os.makedirs(config.STATE_DIR, exist_ok=True)
        from owlnode.dsp import server
        self.server = server
        p = mock.patch.object(NB, "NODES_FILE", os.path.join(config.STATE_DIR, "dsp-nodes.json"))
        p.start()
        self.addCleanup(p.stop)
        H, S = server.Handler, server.SatHandler
        for o, k in ((H, "book"), (H, "inv"), (H, "dep"), (H, "joins"), (H, "registry"), (H, "types"), (S, "sd"), (S, "tv")):
            self.addCleanup(setattr, o, k, getattr(o, k))
        H.book, H.joins, H.registry = NB.NodeBook(), join.Joins(), "http://127.0.0.1:8010"
        H.inv = SimpleNamespace(_probes={}, time=1, book=H.book)
        H.dep = SimpleNamespace(cfg=SimpleNamespace(name="hub", ip="192.0.2.10"))
        S.sd, S.tv = Node("kitchen"), None
        self.hub, self.node = self.serve(H), self.serve(S)

    def serve(self, handler):
        srv = ThreadingHTTPServer(("127.0.0.1", 0), handler)
        threading.Thread(target=srv.serve_forever, daemon=True).start()
        self.addCleanup(srv.server_close)
        self.addCleanup(srv.shutdown)
        return f"127.0.0.1:{srv.server_address[1]}"

    def call(self, method, path, body=None, headers=None, raw=False):
        req = urllib.request.Request(f"http://{self.hub}{path}", method=method, data=json.dumps(body).encode() if body is not None else None,
                                     headers={"Content-Type": "application/json", **(headers or {})})
        try:
            with urllib.request.urlopen(req, timeout=5) as r:
                data = r.read()
                return r.status, data if raw else json.loads(data)
        except urllib.error.HTTPError as e:
            with e:
                return e.code, json.loads(e.read() or b"null")

    def new(self):
        code, r = self.call("POST", "/api/dsp/join", {})
        self.assertEqual(code, 200)
        m = re.fullmatch(r"curl -fsSL http://192\.0\.2\.10:8361/join/(\S+) \| bash", r["line"])
        return f"/api/dsp/join/{m[1]}", r["id"]

    def test_from_the_line_to_the_designer(self):
        at, jid = self.new()
        self.assertIn(b"main \"$@\"", self.call("GET", at + "/script", raw=True)[1])
        self.assertEqual(self.call("GET", at + "/kit", raw=True)[1][:2], b"\x1f\x8b")
        self.assertEqual(self.call("POST", at + "/hello", {"name": "kitchen", "address": "192.0.2.30"}), (200, {"ok": True, "name": "kitchen"}))
        self.call("POST", at + "/step", {"step": "installing\x1b[31m"})
        s = self.call("GET", "/api/dsp/join")[1]["joins"][0]
        self.assertEqual((s["id"], s["state"], s["name"], s["step"]), (jid, "installing", "kitchen", "installing [31m"))
        code, r = self.call("POST", at + "/done", {"address": self.node, "code": "AAAA-AAAA"})
        self.assertEqual(code, 400)
        self.assertIn("wrong pairing code", r["error"])
        self.assertEqual(self.server.Handler.book.entries(), [])
        code, r = self.call("POST", at + "/done", {"address": self.node, "code": auth.pairing_code(), "tv": "ready"})
        self.assertEqual((code, r), (200, {"ok": True, "host": "kitchen", "label": "Kitchen"}))
        rec, e = auth.pairing(), self.server.Handler.book.entries()[0]
        self.assertEqual((rec["registry"], rec["hub"]), ("http://192.0.2.10:8010", "http://192.0.2.10:8361"))
        self.assertNotEqual(rec["key"], auth.house_key())                   # a key of its own, which the hub can make again
        self.assertEqual(rec["key"], auth.node_key(e["salt"]))
        s = self.call("GET", "/api/dsp/join")[1]["joins"][0]
        self.assertEqual((s["state"], s["tv"]), ("joined", "ready"))
        self.assertEqual(self.call("POST", at + "/done", {"address": self.node, "code": auth.pairing_code()})[0], 410)
        self.assertEqual(self.call("GET", at + "/kit")[0], 410)
        dead = self.call("GET", at + "/script", raw=True)[1]                # pasted again: it says so
        self.assertEqual(subprocess.run(["bash"], input=dead, capture_output=True).returncode, 1)

    def test_the_name_of_a_living_machine_is_safe(self):
        book = self.server.Handler.book
        book.nodes["kitchen"] = {"host": "kitchen", "url": "http://192.0.2.20:8362", "label": "K", "added_at": 0, "salt": "s"}
        self.server.Handler.inv._probes["kitchen"] = SimpleNamespace(ok=True)
        at, _ = self.new()
        self.assertEqual(self.call("POST", at + "/hello", {"name": "kitchen", "address": "192.0.2.30"})[1]["name"], "kitchen-2")
        code, r = self.call("POST", at + "/done", {"address": self.node, "code": auth.pairing_code()})
        self.assertEqual(code, 400)
        self.assertIn("another machine is called kitchen", r["error"])
        self.assertEqual(book.entries()[0]["url"], "http://192.0.2.20:8362")
        self.assertIsNone(auth.pairing())

    def test_which_tv_is_this(self):
        from owlnode.dsp import blocks as B, deploy as D
        from owlnode.dsp.ha import HaError, Home
        H = self.server.Handler
        H.types = B.load([os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "dsp", "blocks")])
        H.book.nodes["kitchen"] = {"host": "kitchen", "url": "http://192.0.2.20:8362", "label": "Kitchen", "added_at": 0, "salt": "s"}
        st = {"mode": "satellite", "host": "kitchen", "label": "Kitchen", "area": ""}
        probe = SimpleNamespace(ok=True, seen=True, status=st, url="http://192.0.2.20:8362", error=None, version=VERSION, build=None)
        out = {"id": "pw:kitchen:alsa_output.hdmi-stereo", "label": "HDMI", "host": "kitchen", "class": "sink", "live": True, "node": "alsa_output.hdmi-stereo", "inputs": [1]}
        H.inv = SimpleNamespace(_probes={"kitchen": probe}, time=1, book=H.book, nmos={}, blocks=[out], node_transport={})
        added = []

        def add(*a):
            added.append(a)
            if len(added) > 1:
                raise D.DeployError("kitchen has a TV in the design already")
            return {"ok": True, "block": "screen1"}
        H.dep = SimpleNamespace(cfg=H.dep.cfg, add_screen=add, design={"blocks": [{"id": "s", "type": "screen", "label": "Living room TV", "host": "x", "params": {"tv": "media_player.lg"}}]})
        states = [{"entity_id": "media_player.lg", "state": "on", "attributes": {"device_class": "tv", "friendly_name": "LG", "source_list": ["HDMI 1", "PC"]}},
                  {"entity_id": "media_player.roku", "state": "off", "attributes": {"device_class": "tv", "friendly_name": "Roku", "source_list": ["HDMI\xa01", "HDMI\xa02"]}},
                  {"entity_id": "media_player.speaker", "state": "on", "attributes": {"device_class": "speaker"}}, {"entity_id": "light.x", "state": "on", "attributes": {}}]
        with mock.patch.object(Home, "_ask", lambda s, p, b=None: states):
            self.assertEqual(self.call("GET", "/api/dsp/tv/nowhere")[0], 404)
            self.assertIn("update it first", self.call("GET", "/api/dsp/tv/kitchen")[1]["why"])
            st["tv"] = {"connected": {"output": "HDMI-A-1", "name": "ROKU", "input": 2}, "programs": None}
            self.assertIn("are not set up on Kitchen", self.call("GET", "/api/dsp/tv/kitchen")[1]["why"])
            self.assertEqual(self.call("POST", "/api/dsp/tv", {"host": "kitchen", "label": "TV"})[0], 409)
            st["tv"]["programs"] = {"sink": "screen", "moonlight": True, "phones": False, "jellyfin": False}
            d = self.call("GET", "/api/dsp/tv/kitchen")[1]
        self.assertIsNone(d["why"])
        self.assertEqual([(t["entity"], t["used_by"], t["input"]) for t in d["tvs"]], [("media_player.lg", "Living room TV", None), ("media_player.roku", None, "HDMI\xa02")])
        self.assertEqual((d["suggested"], d["sounds"]), ("media_player.roku", [{"id": out["id"], "label": "HDMI", "hdmi": True}]))
        with mock.patch.object(Home, "_ask", side_effect=HaError("no address")):
            d = self.call("GET", "/api/dsp/tv/kitchen")[1]
            self.assertEqual((d["tvs"], d["ha_error"], d["why"]), ([], "no address", None))
        ask = {"host": "kitchen", "label": "Kitchen TV", "tv": "media_player.roku", "tv_input": "HDMI\xa02", "sound": out["id"]}
        self.assertEqual(self.call("POST", "/api/dsp/tv", dict(ask, sound="pw:hub:secret"))[0], 409)
        self.assertEqual(self.call("POST", "/api/dsp/tv", dict(ask, host="x"))[0], 409)
        self.assertEqual(added, [])
        self.assertEqual(self.call("POST", "/api/dsp/tv", ask), (200, {"ok": True, "block": "screen1"}))
        self.assertEqual(added[0], ("kitchen", "Kitchen TV", {"tv": "media_player.roku", "tv_input": "HDMI\xa02", "sink": "screen", "phones": False, "jellyfin": False}, out["id"]))
        self.assertEqual(self.call("POST", "/api/dsp/tv", ask)[0], 409)
        self.assertEqual(self.call("POST", "/api/dsp/tv", ask, headers={"Origin": "http://evil.example"})[0], 403)

    def test_nothing_without_a_pass_or_from_another_site(self):
        for m, p in (("GET", "/kit"), ("POST", "/hello"), ("POST", "/done"), ("POST", "/step"), ("POST", "/failed")):
            self.assertEqual(self.call(m, "/api/dsp/join/AAAA-AAAA-AAAA" + p, {} if m == "POST" else None)[0], 410, p)
        self.assertEqual(self.call("POST", "/api/dsp/join", {}, headers={"Origin": "http://evil.example"})[0], 403)
        self.assertEqual(self.call("GET", "/api/dsp/join")[1]["joins"], [])


class Keys(unittest.TestCase):
    def setUp(self):
        isolate(self)

    def test_each_node_its_own(self):
        a, b = auth.new_salt(), auth.new_salt()
        ks = {auth.house_key(), auth.node_key(a), auth.node_key(b)}
        self.assertEqual(len(ks), 3)
        self.assertTrue(all(auth.KEY_RE.match(k) for k in ks))
        self.assertEqual(auth.node_key(None), auth.house_key())             # added before nodes had their own
        self.assertEqual(auth.node_key(a), auth.node_key(a))
        proof = auth.move_proof(auth.node_key(a), "ab" * 16, "192.0.2.20")
        self.assertTrue(auth.move_proof_ok("ab" * 16, "192.0.2.20", proof, a))
        self.assertFalse(auth.move_proof_ok("ab" * 16, "192.0.2.20", proof, b))
        self.assertFalse(auth.move_proof_ok("ab" * 16, "192.0.2.20", proof))


if __name__ == "__main__":
    unittest.main()
