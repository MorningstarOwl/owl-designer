"""Two wires with one id (the live design had two `wbv4`, 2026-12-06): a plan, a deploy and the draft refuse a repeat;
a design that is already deployed with one still loads and runs, the later wire renamed and an event saying so."""
import json, os, sys, threading, unittest, urllib.error, urllib.request
from http.server import ThreadingHTTPServer
from unittest import mock

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
sys.path.insert(0, os.path.dirname(__file__))
from owlnode import config  # noqa: E402
from owlnode.dsp import deploy as D, server  # noqa: E402
from owlnode.dsp.compiler import CompileError, compile_design, duplicate_wire_ids, unique_wire_ids  # noqa: E402
from test_compiler_senders import FakeInv, TYPES, design  # noqa: E402
from _owltmp import isolate  # noqa: E402


def repeated():
    des = design(("music|out", "pw:kitchen:spk|in"), ("news|out", "pw:bedroom:spk|in"), ("radio|out", "pw:hub:spk|in"))
    des["wires"][2]["id"] = "w0"                    # the third wire repeats the first one's id
    des["canvas"] = {"signals": {"w0": "Music"}}
    return des


class Compiler(unittest.TestCase):
    def test_a_repeated_wire_id_does_not_compile(self):
        with self.assertRaises(CompileError) as cm:
            compile_design(repeated(), FakeInv(), TYPES)
        self.assertTrue(any(e.startswith("duplicate wire id w0") for e in cm.exception.errors), cm.exception.errors)
        with self.assertRaises(CompileError):                # absent devices tolerated, a repeat is not
            compile_design(repeated(), FakeInv(), TYPES, strict=False)

    def test_unique_ids_compile(self):
        d = design(("music|out", "pw:kitchen:spk|in"), ("news|out", "pw:bedroom:spk|in"))
        self.assertEqual(duplicate_wire_ids(d), [])
        compile_design(d, FakeInv(), TYPES)


class Rename(unittest.TestCase):
    def test_the_later_wire_is_renamed_never_onto_an_id_in_use(self):
        des = repeated()
        des["wires"].append({"id": "w0_2", "from": "tv|out", "to": "pw:hub:spk|in"})
        fixed, renames = unique_wire_ids(des)
        self.assertEqual([w["id"] for w in fixed["wires"]], ["w0", "w1", "w0_3", "w0_2"])
        self.assertEqual(renames, [("w0", "w0_3", "radio|out -> pw:hub:spk|in")])
        self.assertEqual(fixed["canvas"]["signals"], {"w0": "Music", "w0_3": "Music"}, "drawn as before: both as the signal name")
        self.assertEqual([w["id"] for w in des["wires"]], ["w0", "w1", "w0", "w0_2"], "the design passed in is not changed")
        self.assertEqual(duplicate_wire_ids(fixed), [])
        compile_design(fixed, FakeInv(), TYPES)

    def test_nothing_to_rename(self):
        des = design(("music|out", "pw:kitchen:spk|in"))
        self.assertIs(unique_wire_ids(des)[0], des)
        self.assertEqual(unique_wire_ids({})[1], [])


class Deployer(unittest.TestCase):
    def setUp(self):
        isolate(self)
        os.makedirs(config.STATE_DIR, exist_ok=True)
        st = config.STATE_DIR
        p = mock.patch.multiple(D, DESIGN=os.path.join(st, "dsp-design.json"), STATE=os.path.join(st, "dsp-state.json"),
                                PREV=os.path.join(st, "dsp-design.prev.json"), PW_DIR=os.path.join(st, "pw"))
        p.start()
        self.addCleanup(p.stop)

    def test_a_deployed_design_with_a_repeat_loads_and_runs(self):
        config.atomic_write(D.DESIGN, repeated())
        restored = []
        with mock.patch.object(D, "StreamWatcher"), mock.patch.object(D.Deployer, "_restore", lambda s: restored.append(s.design)):
            cfg = config.Node.__new__(config.Node)
            cfg.name = "hub"
            dep = D.Deployer(cfg, FakeInv(), TYPES, taps=None, controller=None)
        self.assertEqual(len(restored), 1, "the design is restored, not refused")
        self.assertEqual([w["id"] for w in restored[0]["wires"]], ["w0", "w1", "w0_2"])
        compile_design(restored[0], FakeInv(), TYPES, strict=False)      # what _restore compiles
        self.assertTrue(any("two wires with the id w0" in e["msg"] and "w0_2" in e["msg"] for e in dep.events), list(dep.events))
        with open(D.DESIGN) as f:
            self.assertEqual([w["id"] for w in json.load(f)["wires"]], ["w0", "w1", "w0_2"], "saved renamed")

    def compiled_by_apply(self, reason):
        dep = D.Deployer.__new__(D.Deployer)
        dep.types, dep.cfg = TYPES, mock.Mock()
        dep.cfg.name = "hub"
        dep.lock, dep.events, dep.state, dep.design, dep.desired = threading.RLock(), [], {}, None, None
        dep.event = lambda m: dep.events.append(m)
        seen = []

        def compile_(design, strict=True):
            seen.append(design)
            return compile_design(design, FakeInv(), TYPES, strict=strict)
        dep._compile = compile_
        with mock.patch.object(dep, "ops", create=True) as ops:
            ops.start_procs.side_effect = RuntimeError("stop here: the compile is what is tested")
            try:
                dep.apply(repeated(), rollback=False, reason=reason)
            except (D.DeployError, RuntimeError) as e:        # a deploy fails on the compile, the others on start_procs
                return seen[0], str(e), dep.events
        return seen[0], None, dep.events

    def test_a_deploy_refuses_a_repeat(self):
        _, err, _ = self.compiled_by_apply("deploy")
        self.assertIn("duplicate wire id w0", err)

    def test_a_rollback_or_a_restored_backup_renames(self):
        for reason in ("rollback", "restore"):
            design_, err, events = self.compiled_by_apply(reason)
            self.assertEqual([w["id"] for w in design_["wires"]], ["w0", "w1", "w0_2"], reason)
            self.assertNotIn("duplicate", err or "", reason)
            self.assertTrue(any("w0_2" in e for e in events), events)


class Api(unittest.TestCase):
    """POST /api/dsp/plan and PUT /api/dsp/draft through the dsp role's HTTP handler."""

    def setUp(self):
        isolate(self)
        os.makedirs(config.STATE_DIR, exist_ok=True)
        p = mock.patch.object(server, "DRAFT", os.path.join(config.STATE_DIR, "dsp-draft.json"))
        p.start()
        self.addCleanup(p.stop)
        dep = D.Deployer.__new__(D.Deployer)
        dep.types, dep.cfg = TYPES, mock.Mock()
        dep.cfg.name = "hub"
        dep.lock, dep.design = threading.RLock(), None
        dep._compile = lambda des, strict=True: compile_design(des, FakeInv(), TYPES, strict=strict)
        saved = server.Handler.dep, server.Handler.ctl
        server.Handler.dep = dep
        server.Handler.ctl = mock.Mock(validate=lambda des: {"warnings": [], "renames": []})
        self.addCleanup(lambda: setattr(server.Handler, "dep", saved[0]) or setattr(server.Handler, "ctl", saved[1]))
        self.srv = ThreadingHTTPServer(("127.0.0.1", 0), server.Handler)
        threading.Thread(target=self.srv.serve_forever, daemon=True).start()
        self.addCleanup(self.srv.server_close)
        self.addCleanup(self.srv.shutdown)

    def call(self, method, path, body):
        req = urllib.request.Request(f"http://127.0.0.1:{self.srv.server_address[1]}{path}", data=json.dumps(body).encode(),
                                     method=method, headers={"Content-Type": "application/json"})
        try:
            with urllib.request.urlopen(req) as r:
                return r.status, json.loads(r.read())
        except urllib.error.HTTPError as e:
            return e.code, json.loads(e.read())

    def test_plan_says_which_id(self):
        code, r = self.call("POST", "/api/dsp/plan", {"design": repeated()})
        self.assertEqual(code, 200)
        self.assertFalse(r["ok"])
        self.assertTrue(any(e.startswith("duplicate wire id w0") for e in r["errors"]), r["errors"])

    def test_draft_refuses_a_repeat_and_keeps_the_last_good_one(self):
        good = design(("music|out", "pw:kitchen:spk|in"))
        self.assertEqual(self.call("PUT", "/api/dsp/draft", {"draft": good})[0], 200)
        code, r = self.call("PUT", "/api/dsp/draft", {"draft": repeated()})
        self.assertEqual(code, 400)
        self.assertIn("duplicate wire id w0", r["error"])
        with open(server.DRAFT) as f:
            self.assertEqual(json.load(f), good)
        self.assertEqual(self.call("PUT", "/api/dsp/draft", {"draft": None})[0], 200, "clearing the draft still works")


if __name__ == "__main__":
    unittest.main()
