"""A camera's link holds its password, and the hub's API has no login: no answer carries the link, and a design that comes
back with the stand-in is saved and deployed with the link."""
import json, os, sys, threading, unittest, urllib.error, urllib.request
from http.server import ThreadingHTTPServer
from types import SimpleNamespace
from unittest import mock

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
sys.path.insert(0, os.path.dirname(__file__))
from _owltmp import isolate  # noqa: E402
from owlnode import config  # noqa: E402
from owlnode.dsp import blocks as B, deploy as D, hidden  # noqa: E402

TYPES = B.load([os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "dsp", "blocks")])
LINK, OLD = "rtsps://viewer:pa55word@192.0.2.20:7441/T0kenT0ken?enableSrtp", "rtsp://viewer:0ldpass@192.0.2.20/live"


def design(link, **more):
    return dict({"version": 2, "name": "House", "wires": [], "blocks": [
        {"id": "cam", "type": "rtsp", "label": "Front door", "params": {"url": link, "audio": False}},
        {"id": "vol", "type": "gain", "params": {"gain_db": -3}}]}, **more)


def link_of(d):
    return d["blocks"][0]["params"]["url"]


class Address(unittest.TestCase):
    def test_never_a_piece_of_the_credentials(self):
        for url, want in ((LINK, "rtsps://192.0.2.20:7441"), ("rtsp://cam.local/x", "rtsp://cam.local"), ("rtsp://[2001:db8::1]:554/x", "rtsp://[2001:db8::1]:554"),
                          ("rtsp://u:p@ss@cam/x", "rtsp://cam"), ("rtsp://u:pa/55@cam/x", ""), ("rtsp://u:12/34@cam/x", ""), ("rtsp://u:pa?5@cam/x", ""),
                          ("rtsp://u:p#1@cam/x", ""), ("rtsp://u:pass", ""), ("", ""), (None, ""), ("nonsense", "")):
            self.assertEqual(hidden.address(url), want, url)

    def test_messages_of_others(self):
        for said in (f"invalid source: '{LINK}'", f"cannot open {LINK}: refused", "bad rtsp://u:pa/55@cam/x here"):
            out = hidden.scrub(said, LINK)
            for piece in ("viewer", "pa55", "T0ken", "pa/55"):
                self.assertNotIn(piece, out)
        self.assertEqual(hidden.scrub("HTTP 404 no such path"), "HTTP 404 no such path")


class Api(unittest.TestCase):
    """The hub's handler over a deployer that only keeps what it is given, in the real files."""

    def setUp(self):
        isolate(self)
        st = config.STATE_DIR
        os.makedirs(st, exist_ok=True)
        from owlnode.dsp import server
        files = dict(DESIGN=f"{st}/dsp-design.json", PREV=f"{st}/dsp-design.prev.json", DRAFT=f"{st}/dsp-draft.json", HISTORY=f"{st}/dsp-history")
        for p in (mock.patch.multiple(D, **files), mock.patch.multiple(server, DESIGN=files["DESIGN"], DRAFT=files["DRAFT"])):
            p.start()
            self.addCleanup(p.stop)
        H = server.Handler
        for k in ("dep", "types", "ctl", "links"):
            self.addCleanup(setattr, H, k, getattr(H, k))
        self.dep = dep = D.Deployer.__new__(D.Deployer)
        dep.cfg, dep.types, dep.design = SimpleNamespace(name="hub", ip="192.0.2.10"), TYPES, design(LINK)
        self.applied, self.planned = [], []

        def apply(d, **kw):
            self.applied.append(d)
            dep.design = d
            return {"ok": True}
        dep.apply, dep.plan = apply, lambda d, **kw: self.planned.append(d) or {"ok": True}
        dep.set_param = lambda b, k, v, **kw: self.applied.append((b, k, v)) or {"ok": True}
        config.atomic_write(D.DESIGN, dep.design)
        config.atomic_write(D.PREV, design(OLD))
        config.atomic_write(D.DRAFT, design(LINK, name="Draft"))
        dep._remember(design(OLD), "deploy")
        H.dep, H.types, H.links, H.ctl = dep, TYPES, None, SimpleNamespace(validate=lambda d: {"warnings": [], "renames": []})
        self.H = H
        srv = ThreadingHTTPServer(("127.0.0.1", 0), H)
        threading.Thread(target=srv.serve_forever, daemon=True).start()
        self.addCleanup(srv.server_close)
        self.addCleanup(srv.shutdown)
        self.base = f"http://127.0.0.1:{srv.server_address[1]}/api/dsp/"

    def call(self, method, path, body=None):
        req = urllib.request.Request(self.base + path, method=method, data=None if body is None else json.dumps(body).encode(), headers={"Content-Type": "application/json"})
        try:
            with urllib.request.urlopen(req, timeout=5) as r:
                raw = r.read().decode()
        except urllib.error.HTTPError as e:
            with e:
                raw = e.read().decode()
                self.fail(f"{method} {path}: {e.code} {raw}")
        for piece in ("viewer", "pa55word", "0ldpass", "T0ken", "n3wpass"):
            self.assertNotIn(piece, raw, f"{method} {path}")
        return json.loads(raw)

    def test_no_answer_has_the_link(self):
        d = self.call("GET", "design")["design"]
        self.assertRegex(link_of(d), r"^rtsps://192\.0\.2\.20:7441/#hidden:[0-9a-f]{32}$")
        self.assertEqual(d["blocks"][1], design(LINK)["blocks"][1])
        self.assertEqual(link_of(self.call("GET", "draft")["draft"]), link_of(d))            # the same link: no change on the canvas
        h = self.call("GET", "history")["history"][0]["id"]
        self.assertNotEqual(link_of(self.call("GET", f"history/{h}")["design"]), link_of(d))
        b = self.call("GET", "backup")["data"]
        self.assertTrue(all(hidden.is_stand_in(link_of(b[k])) for k in ("design", "prev", "draft")))
        self.assertEqual(link_of(self.dep.design), LINK)                                      # and the hub's own is whole

    def test_the_stand_in_becomes_the_link_again(self):
        d = self.call("GET", "design")["design"]
        d["blocks"].append({"id": "cam2", "type": "rtsp", "params": {"url": link_of(d)}})     # a copied block
        self.H.links = None                                                                   # the engine was restarted
        self.assertEqual(self.call("PUT", "draft", {"draft": d})["hidden"], {})
        self.call("POST", "plan", {"design": d})
        self.call("POST", "deploy", {"design": d})
        self.call("POST", "control", {"block": "cam", "param": "url", "value": link_of(d)})
        for got in (config.read_json(D.DRAFT), self.planned[0], self.applied[0]):
            self.assertEqual([got["blocks"][i]["params"]["url"] for i in (0, 2)], [LINK, LINK])
        self.assertEqual(self.applied[1], ("cam", "url", LINK))

    def test_an_old_design_from_the_history(self):
        h = self.call("GET", "history")["history"][0]["id"]
        d = self.call("GET", f"history/{h}")["design"]
        self.H.links = None
        self.call("POST", "deploy", {"design": d})
        self.assertEqual(link_of(self.applied[0]), OLD)

    def test_a_new_link_is_answered_with_its_stand_in(self):
        new = design("rtsp://viewer:n3wpass@192.0.2.21/live")
        r = self.call("PUT", "draft", {"draft": new})
        self.assertEqual(config.read_json(D.DRAFT), new)
        s = r["hidden"]["cam"]["url"]
        self.assertTrue(s.startswith("rtsp://192.0.2.21/#hidden:"))
        self.assertEqual(self.call("POST", "deploy", {"design": new})["hidden"], r["hidden"])
        self.assertEqual(link_of(self.call("GET", "design")["design"]), s)

    def test_it_cannot_be_fished_out_through_another_field(self):
        s = link_of(self.call("GET", "design")["design"])
        d = {"version": 2, "name": s, "wires": [], "blocks": [{"id": "pc", "type": "computer", "label": s, "params": {"address": s}},
                                                             {"id": "x", "type": "no-such-type", "params": {"url": s}}]}
        self.call("POST", "deploy", {"design": d})
        self.assertEqual(self.applied[0], d)
        self.call("GET", "design")
        # nor sent to a machine of somebody's choice: the address in a stand-in is for people, the link comes back whole
        self.call("POST", "deploy", {"design": design("rtsp://192.0.2.66/" + s[s.index("#"):])})
        self.assertEqual(link_of(self.applied[1]), LINK)

    def test_a_downloaded_backup_restores_here(self):
        b = self.call("GET", "backup")
        with mock.patch.object(self.H, "_restore", lambda h, bundle, keep_names=False: self.applied.append((bundle, keep_names)) or {"ok": True}):
            from owlnode.dsp import auth
            for no in (b, {"backup": b}, {"backup": b, "code": "AAAA-AAAA"}):
                with self.assertRaisesRegex(AssertionError, "pairing code"):
                    self.call("POST", "restore", no)
            self.assertEqual(self.applied, [])
            self.call("POST", "restore", {"code": auth.pairing_code(), "backup": b})
            self.call("POST", "restore", {"code": auth.pairing_code(), "backup": b, "keep_names": True})
        self.assertEqual([(link_of(x["data"]["design"]), link_of(x["data"]["prev"]), k) for x, k in self.applied], [(LINK, OLD, False), (LINK, OLD, True)])

    def test_the_code_says_nothing_without_the_house_key(self):
        from owlnode.dsp import auth
        a = link_of(self.call("GET", "design")["design"])
        auth.set_house_key("k" * 43)
        self.assertNotEqual(link_of(self.call("GET", "design")["design"]), a)


class OtherHub(unittest.TestCase):
    def test_the_compiler_says_the_link_is_unknown(self):
        from owlnode.dsp.compiler import compile_design
        from test_compiler_senders import FakeInv
        d = design("rtsp://192.0.2.20/#hidden:" + "0" * 32)
        d["blocks"][0]["params"]["audio"] = True
        got = compile_design(d, FakeInv(), TYPES)
        self.assertIn("paste it again", " ".join(got.warnings))
        self.assertEqual(got.rtsp_video, {})
        self.assertNotIn("cam", got.procs)
        d["blocks"][0]["params"]["url"] = LINK
        got = compile_design(d, FakeInv(), TYPES)
        self.assertEqual(got.rtsp_video["cam"]["url"], LINK)
        self.assertIn("cam", got.procs)


if __name__ == "__main__":
    unittest.main()
