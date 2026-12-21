"""One voice assistant per room (0.14): several Voice assistant blocks in a design, each its own Wyoming satellite on its
own port. The block on port 10700 is the hub's original satellite (voice.* controls, dsp-voice.json, the HA device it
always had); another block gets voice.<block>.*, its own state file and mDNS name, and is started and stopped as
deploys bring and drop it. A room whose mic is on another machine puts its AEC on the hub, fed across the network."""
import json, os, sys, tempfile, unittest
from types import SimpleNamespace

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))           # the compiler test's FakeInv
from owlnode import config  # noqa: E402
from owlnode.dsp import backup as BK  # noqa: E402
from owlnode.dsp import mqtt as M  # noqa: E402
from owlnode.dsp import voice as V  # noqa: E402
from owlnode.dsp.compiler import CompileError, compile_design  # noqa: E402
from owlnode.dsp.controls import Controls  # noqa: E402
from test_compiler_senders import HUB, TYPES, FakeInv  # noqa: E402


def rooms_design(bedroom_port=10701, with_living=True):
    """The living room's assistant on the hub's own mic, the bedroom's on a mic and a TV feed from the bedroom node,
    echo-cancelled on the hub, its replies sent back to the bedroom speaker through a gain on the hub."""
    blocks = [{"id": "aecb", "type": "aec", "label": "Bedroom AEC"},
              {"id": "assistb", "type": "assist", "label": "Bedroom assistant", "params": {"port": bedroom_port, "area": "Master Bedroom"}},
              {"id": "repb", "type": "gain", "label": "Bedroom reply volume"}]
    wires = [("pw:bedroom:mic|out", "aecb|mic"), ("pw:bedroom:mic|out", "aecb|reference"),
             ("aecb|clean", "assistb|listen"), ("assistb|reply", "repb|in"), ("repb|out", "pw:bedroom:spk|in")]
    if with_living:
        blocks += [{"id": "aecl", "type": "aec", "label": "AEC"}, {"id": "assistl", "type": "assist", "label": "Voice assistant"},
                   {"id": "repl", "type": "gain", "label": "Voice reply volume"}]
        wires += [("aecl|clean", "assistl|listen"), ("assistl|reply", "repl|in"), ("repl|out", f"pw:{HUB}:spk|in")]
    return {"name": "house", "blocks": blocks, "wires": [{"id": f"w{i}", "from": f, "to": t} for i, (f, t) in enumerate(wires)]}


class Compile(unittest.TestCase):
    def test_two_rooms_compile_each_bound_to_its_own_wires(self):
        d = compile_design(rooms_design(), FakeInv(), TYPES)
        self.assertEqual(sorted(d.voices), ["assistb", "assistl"])
        self.assertIs(d.voice, d.voices["assistl"])                       # port 10700: the original satellite
        b, liv = d.voices["assistb"], d.voices["assistl"]
        self.assertEqual((b["port"], b["area"], liv["port"], liv["area"]), (10701, "Master Bedroom", 10700, None))
        self.assertEqual(b["mic"], "owl-aecb-clean")
        self.assertEqual(liv["mic"], "owl-aecl-clean")
        self.assertNotEqual(b["reply"], liv["reply"])
        self.assertIn("repb", b["reply"])
        self.assertIn("repl", liv["reply"])
        self.assertFalse([w for w in d.warnings if "voice assistant" in w], d.warnings)

    def test_the_bedroom_mic_crosses_the_network_into_the_hub_aec(self):
        d = compile_design(rooms_design(), FakeInv(), TYPES)
        sat_links = [(l["src"]["node"], l["dst"]["node"]) for l in d.shares["bedroom"]["links"]]
        self.assertIn(("alsa_input.bedroom", "aes67-tx-bedroom"), sat_links)       # mic -> the bedroom's sender
        hub_dsts = {l["dst"]["node"] for l in d.links}
        self.assertTrue({"owl-aecb-mic", "owl-aecb-ref"} <= hub_dsts, hub_dsts)    # hub receiver -> the hub AEC

    def test_two_assistants_on_one_port_is_an_error(self):
        with self.assertRaises(CompileError) as e:
            compile_design(rooms_design(bedroom_port=10700), FakeInv(), TYPES)
        self.assertIn("Wyoming port 10700 is already Bedroom assistant's", str(e.exception))

    def test_listen_from_another_machine_says_to_use_a_hub_aec(self):
        des = {"name": "t", "blocks": [{"id": "a", "type": "assist", "params": {"port": 10701}}],
               "wires": [{"id": "w", "from": "pw:bedroom:mic|out", "to": "a|listen"}]}
        with self.assertRaises(CompileError) as e:
            compile_design(des, FakeInv(), TYPES)
        self.assertIn("wire it into an AEC on the hub", str(e.exception))

    def test_a_single_assistant_is_unchanged(self):
        d = compile_design(rooms_design(with_living=False, bedroom_port=10700), FakeInv(), TYPES)
        self.assertIs(d.voice, d.voices["assistb"])


class Dep:
    def __init__(self, desired=None):
        self.desired, self.design, self.state, self.on_change = desired, None, {}, None


def cfg():
    return SimpleNamespace(name="livingroom", label="livingroom", area="Living Room", ip="127.0.0.1")


class StateDir(unittest.TestCase):
    def setUp(self):
        self._saved, config.STATE_DIR = config.STATE_DIR, tempfile.mkdtemp(prefix="owl-voices-")

    def tearDown(self):
        config.STATE_DIR = self._saved


class Identity(StateDir):
    def test_the_original_satellite_keeps_its_names(self):
        v = V.Voice(cfg(), Dep(), None)
        self.assertEqual((v.port, v.prefix, v.mdns, v.name), (10700, "voice", "owl-dsp-livingroom", "Owl DSP livingroom"))
        self.assertEqual(os.path.basename(v.state_file), "dsp-voice.json")

    def test_a_room_satellite_has_its_own(self):
        v = V.Voice(cfg(), Dep(), None, port=10701, block="assistb", label="Bedroom assistant", area="Master Bedroom")
        self.assertEqual((v.port, v.prefix, v.mdns), (10701, "voice.assistb", "owl-dsp-livingroom-assistb"))
        self.assertEqual(v.name, "Owl DSP livingroom Bedroom assistant")
        self.assertEqual(os.path.basename(v.state_file), "dsp-voice-assistb.json")
        self.assertEqual(v._info()["satellite"]["area"], "Master Bedroom")

    def test_each_satellite_binds_to_its_block_and_only_the_original_guesses(self):
        dep = Dep(compile_design(rooms_design(), FakeInv(), TYPES))
        orig, room = V.Voice(cfg(), dep, None), V.Voice(cfg(), dep, None, port=10701, block="assistb")
        self.assertEqual((orig.mic_node(), room.mic_node()), ("owl-aecl-clean", "owl-aecb-clean"))
        only_room = Dep(compile_design(rooms_design(with_living=False), FakeInv(), TYPES))
        self.assertIsNone(V.Voice(cfg(), only_room, None).mic_node())   # a design with assistants: no guessing
        legacy = SimpleNamespace(voices={}, voice=None, block_nodes={"aec1": ["owl-aec1-mic", "owl-aec1-clean"]})
        self.assertEqual(V.Voice(cfg(), Dep(legacy), None).mic_node(), "owl-aec1-clean")
        self.assertIsNone(V.Voice(cfg(), Dep(legacy), None, port=10701, block="x").mic_node())


class FakeSat:
    """A satellite that records start/stop instead of opening a port."""
    made = []

    def __init__(self, cfg, dep, bus, port=None, block=None, label=None, area=None, aliases=None, scope=None):
        self.cfg, self.dep, self.port, self.block_id, self.label, self.area = cfg, dep, port or V.PRIMARY_PORT, block, label, area
        self.aliases, self.scope = list(aliases or []), scope or "room"
        self.prefix = "voice" if block is None else f"voice.{block}"
        self.mdns = f"owl-dsp-test-{block}"
        self.name, self.alive, self.stopped = label or "orig", False, False
        FakeSat.made.append(self)

    def start(self):
        self.alive = True

    def stop(self):
        self.alive, self.stopped = False, True

    def is_alive(self):
        return self.alive

    def _block(self):
        return None

    def status(self):
        return {"prefix": self.prefix, "satellite": self.block_id, "port": self.port, "state": "idle", "hold": False,
                "wake": False, "mic_live": False, "ha": "disconnected"}


class Set(unittest.TestCase):
    def setUp(self):
        FakeSat.made = []
        self.dep = Dep(compile_design(rooms_design(), FakeInv(), TYPES))
        self.vs = V.VoiceSet(cfg(), self.dep, None, make=FakeSat)
        self.changes = []
        self.vs.on_change = lambda: self.changes.append(1)

    def test_a_room_assistant_starts_with_the_design_and_stops_without_it(self):
        self.assertTrue(self.vs.sync())
        room = self.vs.get("assistb")
        self.assertEqual((room.port, room.alive, room.area), (10701, True, "Master Bedroom"))
        self.assertEqual([v.block_id for v in self.vs.all()], [None, "assistb"])    # the original is not duplicated
        self.assertFalse(self.vs.sync())                                            # nothing changed
        self.dep.desired = compile_design(rooms_design(with_living=True, bedroom_port=10702), FakeInv(), TYPES)
        self.assertTrue(self.vs.sync())
        self.assertTrue(room.stopped)                                               # moved port: a new satellite
        self.assertEqual(self.vs.get("assistb").port, 10702)
        self.dep.desired = compile_design({"name": "empty", "blocks": [], "wires": []}, FakeInv(), TYPES)
        self.vs.sync()
        self.assertIsNone(self.vs.get("assistb"))
        self.assertEqual(len(self.changes), 3)

    def test_the_original_satellite_takes_its_blocks_area(self):
        # parliament (no area of its own) took over the living room's assistant on 2026-12-07 and announced no area
        self.vs.sync()                                       # starts the bedroom's
        self.assertFalse(self.vs.sync())                     # no area on its block: the node's own, nothing changes
        self.assertIsNone(self.vs.primary.area)
        design = rooms_design()
        next(b for b in design["blocks"] if b["id"] == "assistl")["params"] = {"area": "Living Room"}
        self.dep.desired = compile_design(design, FakeInv(), TYPES)
        self.assertTrue(self.vs.sync())
        self.assertEqual(self.vs.primary.area, "Living Room")
        self.dep.desired = compile_design(rooms_design(), FakeInv(), TYPES)
        self.assertTrue(self.vs.sync())
        self.assertIsNone(self.vs.primary.area)

    def test_a_dead_satellite_is_retried_after_a_pause(self):
        self.vs.sync()
        self.vs.get("assistb").alive = False                       # its port was taken: run() returned
        self.vs.sync()
        self.assertIsNone(self.vs.get("assistb"))
        self.vs.sync()
        self.assertIsNone(self.vs.get("assistb"))                  # not hammered every few seconds
        self.vs._retry_at["assistb"] = 0
        self.vs.sync()
        self.assertTrue(self.vs.get("assistb").alive)


class ControlsPerRoom(unittest.TestCase):
    def setUp(self):
        FakeSat.made = []
        design = rooms_design()
        self.dep = Dep(compile_design(design, FakeInv(), TYPES))
        self.dep.design = design
        self.ctl = Controls(self.dep, TYPES, inv=None, cfg=cfg())
        self.vs = V.VoiceSet(cfg(), self.dep, None, make=FakeSat)
        self.ctl.voice, self.ctl.voices = self.vs.primary, self.vs
        self.vs.sync(notify=False)

    def test_each_room_has_its_own_controls_and_the_port_is_not_one(self):
        built = self.ctl.refresh(force=True)
        keys = set(built["by_key"]) | set(built["voice"])
        self.assertTrue({"voice.ptt", "voice.wake_word", "voice.assistb.ptt", "voice.assistb.wake_word"} <= keys)
        self.assertFalse([k for k in keys if k.endswith((".port", ".area"))], keys)
        c = self.ctl.resolve("voice.assistb.ptt_hold")
        self.assertEqual((c["field"], c["satellite"], c["label"]), ("ptt_hold", "assistb", "Bedroom assistant: Talk (hold)"))
        self.assertEqual([v.status()["prefix"] for v in self.ctl.satellites()], ["voice", "voice.assistb"])

    def test_a_control_reaches_its_own_satellite(self):
        calls = []
        for v in self.vs.all():
            v.ptt = (lambda who: lambda source="": calls.append(who) or {"ok": True})(v.prefix)
        self.ctl.set("voice.assistb.ptt", None)
        self.ctl.set("voice.ptt", None)
        self.assertEqual(calls, ["voice.assistb", "voice"])


class Mqtt(unittest.TestCase):
    def test_a_room_publishes_under_its_own_prefix(self):
        b = M.Bridge.__new__(M.Bridge)
        sent = {}
        b.base, b.connected = "owl-dsp/t", True
        b.client = SimpleNamespace(publish=lambda t, p, qos=0, retain=False: sent.__setitem__(t, p))
        b.publish_voice({"prefix": "voice.assistb", "state": "wake", "mic_live": True, "wake": True, "ha": "connected"})
        self.assertEqual(sent["owl-dsp/t/control/voice.assistb.state/state"], "wake")
        self.assertEqual(sent["owl-dsp/t/control/voice.assistb.wake_word/state"], "ON")
        self.assertFalse([t for t in sent if "/voice.state/" in t])


class Backup(StateDir):
    def test_room_switches_travel_and_a_bad_name_is_not_written(self):
        config.atomic_write(os.path.join(config.STATE_DIR, "dsp-voice-assistb.json"), {"wake": True, "wake_model": "hey_jarvis"})
        bundle = BK.make("livingroom")
        self.assertEqual(bundle["data"]["voices"], {"assistb": {"wake": True, "wake_model": "hey_jarvis"}})
        bundle["data"]["voices"]["../../etc/evil"] = {"wake": True}
        config.STATE_DIR = tempfile.mkdtemp(prefix="owl-voices-new-")
        out = BK.restore(bundle, "newhub")
        self.assertIn("voice assistb", out["restored"])
        self.assertEqual(os.listdir(config.STATE_DIR), ["dsp-voice-assistb.json"])
        with open(os.path.join(config.STATE_DIR, "dsp-voice-assistb.json")) as f:
            self.assertTrue(json.load(f)["wake"])




class EarlyWakeSwitch(StateDir):
    def test_switched_on_before_home_assistant_connects_is_remembered(self):
        events = []
        bus = SimpleNamespace(publish=events.append)
        v = V.Voice(cfg(), Dep(), bus, port=10701, block="assistb", label="Bedroom assistant")
        r = v.set_wake(True, source="panel")
        self.assertEqual((r["ok"], r["wake"], r["wake_wanted"]), (True, False, True))
        self.assertTrue(v.wake_wanted)
        with open(v.state_file) as f:
            self.assertTrue(json.load(f)["wake"])                      # survives a restart until HA connects
        again = V.Voice(cfg(), Dep(), bus, port=10701, block="assistb", label="Bedroom assistant")
        self.assertTrue(again.wake_wanted)

    def test_a_room_satellite_tags_its_log_lines(self):
        said = []
        orig = V.log
        V.log = lambda *a: said.append(" ".join(str(x) for x in a))
        try:
            V.Voice(cfg(), Dep(), None, port=10701, block="assistb", label="Bedroom assistant")._log("hello")
            V.Voice(cfg(), Dep(), None)._log("hello")
        finally:
            V.log = orig
        self.assertEqual(said, ["[Bedroom assistant] hello", "hello"])


class WakeResumeWaitsForTheMic(StateDir):
    """The hub's boot: the original satellite is up and Home Assistant runs it before the deployer restores the design,
    so the resume of the persisted wake switch finds no mic. It must listen once the restore wires one, without HA
    having to reconnect (2026-12-08: the living room stayed idle after every reboot)."""

    def setUp(self):
        super().setUp()
        self._env = os.environ.pop("OWL_VOICE_MIC", None)
        config.atomic_write(os.path.join(config.STATE_DIR, "dsp-voice.json"), {"wake": True})   # the switch was on
        FakeSat.made = []
        self.dep = Dep()                                                   # nothing restored yet
        self.v = V.Voice(cfg(), self.dep, SimpleNamespace(publish=lambda e: None))
        self.started = []
        self.v._start_wake_stream = self.started.append                   # no pw-record, no Wyoming link
        self.v.ha_connected = self.v.ha_enabled = True                     # HA linked and sent run-satellite
        self.vs = V.VoiceSet(cfg(), self.dep, None,
                             make=lambda *a, **kw: self.v if kw.get("block") is None else FakeSat(*a, **kw))

    def tearDown(self):
        if self._env is not None:
            os.environ["OWL_VOICE_MIC"] = self._env
        super().tearDown()

    def test_ha_enables_before_the_design_then_the_restore_wires_the_mic(self):
        self.assertTrue(self.v.wake_wanted)
        self.v._resume_if_wanted("HA enabled the satellite")
        self.assertFalse(self.v.wake)
        self.assertEqual(self.started, [])
        self.vs.sync(notify=False)                                         # a sync with no design: still waiting
        self.assertFalse(self.v.wake)
        self.dep.desired = compile_design(rooms_design(), FakeInv(), TYPES)  # the deployer restores the design
        self.vs.sync(notify=False)
        self.assertTrue(self.v.wake)
        self.assertEqual(self.started, ["owl-aecl-clean"])
        self.vs.sync(notify=False)                                         # once: later syncs leave it alone
        self.assertEqual(self.started, ["owl-aecl-clean"])

    def test_another_failure_after_the_mic_arrives_is_not_retried(self):
        self.v._resume_if_wanted("HA enabled the satellite")
        calls = []

        def broken(on, source="api"):
            calls.append(source)
            raise RuntimeError("something else")
        self.v.set_wake = broken
        self.dep.desired = compile_design(rooms_design(), FakeInv(), TYPES)
        self.vs.sync(notify=False)
        self.vs.sync(notify=False)
        self.assertFalse(self.v.mic_wired())
        self.assertEqual(len(calls), 1, calls)

    def test_an_explicit_off_drops_the_waiting_resume(self):
        self.v._resume_if_wanted("HA enabled the satellite")
        self.v.wake = True                                                 # (on in some other way, then switched off)
        self.v._stop_listening = self.v._abort_play = lambda *a, **kw: None
        self.v.set_wake(False, source="panel")
        self.dep.desired = compile_design(rooms_design(), FakeInv(), TYPES)
        self.vs.sync(notify=False)
        self.assertFalse(self.v.wake)
        self.assertEqual(self.started, [])


if __name__ == "__main__":
    unittest.main()
