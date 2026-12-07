"""Nothing from the network becomes code or config (roadmap phase 1a): a node renders its block processes itself from
block types and parameters and ignores configs and `#!owl-cmd` command lines in a share; strings from a design are
escaped in block configs and cannot be read as template expressions; names that become PipeWire node names are
validated; control names that would reach pw-cli's command line are checked."""
import os, re, sys, threading, unittest
from types import SimpleNamespace

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
from owlnode.dsp import blocks as B  # noqa: E402
from owlnode.dsp import satellite as S  # noqa: E402
from owlnode.dsp.compiler import CompileError, compile_design  # noqa: E402

TYPES = B.load()
EVIL_CMD = B.CMD_PREFIX + '["sh", "-c", "touch /tmp/owl-pwned"]'


def executor():
    """A ShareDeployer without PipeWire: only what render/checked/control use."""
    sd = object.__new__(S.ShareDeployer)
    sd.cfg, sd.types = SimpleNamespace(name="kitchen"), TYPES
    sd.lock, sd.events, sd._warned_procs = threading.RLock(), [], False
    sd.ops = SimpleNamespace(procs={}, send_controls=lambda c: len(c))
    sd.persist_share = lambda: None
    sd.event = lambda msg: sd.events.append(msg)
    return sd


def unescaped_quotes(line):
    return len(re.findall(r'(?<!\\)"', line))


class NodeRendersItsOwnProcesses(unittest.TestCase):
    def test_configs_and_command_lines_from_the_hub_are_ignored(self):
        sd = executor()
        share = {"blocks": {"vol": {"type": "gain", "label": "Kitchen volume", "params": {"gain_db": -6}}},
                 "procs": {"vol": EVIL_CMD, "x": EVIL_CMD}, "block_nodes": {}, "links": [], "taps": {}, "controls": []}
        got = sd.checked(share)
        bt = TYPES["gain"]
        self.assertEqual(got["procs"], {"vol": bt.render_conf(bt.ctx("vol", "Kitchen volume", {"gain_db": -6}))})
        self.assertNotIn("owl-cmd", "".join(got["procs"].values()))
        self.assertEqual(sd.checked({"procs": {"x": EVIL_CMD}})["procs"], {})          # configs alone run nothing

    def test_ids_types_and_engines_are_checked(self):
        sd = executor()
        for blocks, why in (({"../../etc/x": {"type": "gain"}}, "must match"), ({"g": {"type": "nope"}}, "update it"),
                            ({"cam": {"type": "rtsp", "params": {"url": "rtsp://x/1"}}}, "does not run on a node"),
                            ({"g": "gain"}, "expected")):
            with self.assertRaises(ValueError) as e:
                sd.render(blocks)
            self.assertIn(why, str(e.exception))
        self.assertEqual(sd.render({"m": {"type": "meter", "params": {}}}), {})           # a meter is a tap, no process

    def test_live_params_rerender_here_and_procs_are_ignored(self):
        sd = executor()
        sd.share = sd.checked({"blocks": {"vol": {"type": "gain", "label": "Vol", "params": {"gain_db": 0}}}})
        before = sd.share["procs"]["vol"]
        r = sd.control([["owl-vol-in", "g0:Gain 1", 0.5]], params={"vol": {"gain_db": -12}}, procs={"vol": EVIL_CMD})
        self.assertTrue(r["ok"])
        self.assertNotEqual(sd.share["procs"]["vol"], before)
        self.assertNotIn("owl-cmd", sd.share["procs"]["vol"])
        self.assertEqual(sd.share["blocks"]["vol"]["params"], {"gain_db": -12})
        sd.control([], procs={"vol": EVIL_CMD})
        self.assertNotIn("owl-cmd", sd.share["procs"]["vol"])
        self.assertTrue(any("older than 0.14" in e for e in sd.events))

    def test_control_names_cannot_write_pw_cli_commands(self):
        self.assertEqual(S.checked_control(["owl-vol-in", "g0:Gain 1", 1]), ["owl-vol-in", "g0:Gain 1", 1.0])
        for bad in (["n", 'g0:Gain" 1 ] }\nload-module libpipewire-module-x', 0.5], ["n\nquit", "c", 1], ["n", "c", "nan"],
                    ["n", "c", float("inf")], ["n", "c"], "n c 1", ["n", "{c}", 1]):
            with self.assertRaises(ValueError, msg=repr(bad)):
                S.checked_control(bad)


class TemplatesEscapeDesignStrings(unittest.TestCase):
    def test_a_label_cannot_leave_its_quotes(self):
        evil = 'Evil" } ] context.exec = [ { path = "/bin/sh" args = "-c id" } ] #\nx'
        for t in ("gain", "eq", "ducker", "aec", "mixer"):
            bt = TYPES[t]
            conf = bt.render_conf(bt.ctx("b1", evil, {}))
            self.assertNotIn('Evil" }', conf, t)
            for line in conf.splitlines():
                self.assertEqual(unescaped_quotes(line) % 2, 0, f"{t}: {line}")

    def test_a_label_is_not_a_template(self):
        bt = TYPES["gain"]
        conf = bt.render_conf(bt.ctx("b1", "${p.gain_db} ${id}", {"gain_db": -7}))
        self.assertIn("$(p.gain_db) $(id)", conf)

    def test_app_input_names_are_node_names(self):
        bt = TYPES["appsink"]
        self.assertEqual(bt.invalid_params({"name": "squeeze_kitchen.1"}), [])
        self.assertTrue(bt.invalid_params({"name": 'x" } { evil'}))
        self.assertEqual(bt.coerce({"name": "a:b"})["name"], "")                # never reaches a template
        self.assertEqual(bt.node_map(bt.ctx("ai", "App", {"name": 'x"y'}))["out"]["node"], "owl-ai-out")

    def test_the_compiler_says_so(self):
        inv = SimpleNamespace(cfg=SimpleNamespace(name="hub"), sats={}, hub_senders=[], hub_receivers=[], node_transport={},
                              blocks=[], block=lambda bid: None, port=lambda bid, pid: (None, None))
        with self.assertRaises(CompileError) as e:
            compile_design({"name": "x", "blocks": [{"id": "ai", "type": "appsink", "params": {"name": "bad name"}}], "wires": []}, inv, TYPES)
        self.assertIn("Sink name", str(e.exception))


if __name__ == "__main__":
    unittest.main()
