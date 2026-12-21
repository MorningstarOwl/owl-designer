"""The Nyx block: a voice assistant that knows which room she is in.

`nyx` is `assist` plus a room — the same ports, the same satellite machinery, and her `area` carried into the compiled
voice entry that `owl_router` reads off Home Assistant's device registry. Converting an `assist` block to `nyx` must
keep its wires, so the port ids are identical (the last test here pins that).
"""
import os
import sys
import unittest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
from owlnode.dsp.compiler import CompileError, compile_design  # noqa: E402
from test_compiler_senders import HUB, TYPES, FakeInv  # noqa: E402


def nyx_design(port=10701, area="Master Bedroom", label="Nyx", host=None):
    block = {"id": "nx", "type": "nyx", "label": label, "params": {"port": port, "area": area}}
    if host:
        block["host"] = host
    blocks = [{"id": "aec1", "type": "aec", "label": "AEC"}, block,
              {"id": "rep", "type": "gain", "label": "Reply volume"}]
    wires = [("aec1|clean", "nx|listen"), ("nx|reply", "rep|in"), ("rep|out", f"pw:{HUB}:spk|in")]
    return {"name": "house", "blocks": blocks,
            "wires": [{"id": f"w{i}", "from": f, "to": t} for i, (f, t) in enumerate(wires)]}


class Nyx(unittest.TestCase):
    def test_a_nyx_is_a_satellite_with_a_room(self):
        d = compile_design(nyx_design(), FakeInv(), TYPES)
        v = d.voices["nx"]
        self.assertEqual((v["port"], v["area"]), (10701, "Master Bedroom"))
        self.assertEqual(v["mic"], "owl-aec1-clean")            # the AEC's clean mic, by wire
        self.assertIn("rep", v["reply"])                        # through the reply gain, by wire
        self.assertFalse([w for w in d.warnings if "Nyx" in w], d.warnings)

    def test_a_nyx_without_a_room_warns(self):
        d = compile_design(nyx_design(area=""), FakeInv(), TYPES)
        self.assertTrue(any("a Nyx needs an area" in w for w in d.warnings), d.warnings)

    def test_two_nyxes_in_one_room_warn(self):
        des = nyx_design(port=10701, area="Master Bedroom", label="Nyx bedroom")
        des["blocks"].append({"id": "nx2", "type": "nyx", "label": "Nyx again",
                              "params": {"port": 10702, "area": "master bedroom"}})
        des["wires"].append({"id": "w9", "from": "aec1|clean", "to": "nx2|listen"})
        d = compile_design(des, FakeInv(), TYPES)
        self.assertTrue(any("is already the Nyx in Master Bedroom" in w for w in d.warnings), d.warnings)
    def test_a_nyx_runs_on_the_hub_only(self):
        with self.assertRaises(CompileError) as e:
            compile_design(nyx_design(host="bedroom"), FakeInv(), TYPES)
        self.assertIn("runs on the hub only", str(e.exception))

    def test_converting_an_assist_block_keeps_its_wires(self):
        """Same port ids on both types: a design's wires survive a type change in place."""
        assist, nyx = TYPES["assist"], TYPES["nyx"]
        self.assertEqual([p["id"] for p in assist.inputs], [p["id"] for p in nyx.inputs])
        self.assertEqual([p["id"] for p in assist.outputs], [p["id"] for p in nyx.outputs])
        self.assertEqual(assist.engine, nyx.engine)
        # nyx adds what only a located assistant can have (the words that mean her room, her reach); assist's survive
        self.assertTrue(set(assist.params) <= set(nyx.params), set(nyx.params) - set(assist.params))
        self.assertEqual(set(nyx.params) - set(assist.params), {"aliases", "scope"})

    def test_aliases_and_reach_travel_with_the_room(self):
        des = nyx_design(area="Master Bedroom")
        des["blocks"][1]["params"].update({"aliases": "bedroom, our room", "scope": "house"})
        d = compile_design(des, FakeInv(), TYPES)
        v = d.voices["nx"]
        self.assertEqual(v["aliases"], ["bedroom", "our room"])
        self.assertEqual(v["scope"], "house")
        self.assertFalse([w for w in d.warnings if "alias" in w or "reach" in w], d.warnings)

    def test_a_scope_other_than_house_is_room(self):
        des = nyx_design(area="Kitchen")
        des["blocks"][1]["params"]["scope"] = "room"
        self.assertEqual(compile_design(des, FakeInv(), TYPES).voices["nx"]["scope"], "room")

    def test_aliases_without_a_room_warn(self):
        des = nyx_design(area="")
        des["blocks"][1]["params"].update({"aliases": "bedroom", "scope": "house"})
        w = compile_design(des, FakeInv(), TYPES).warnings
        self.assertTrue(any("nothing for them to mean" in x for x in w), w)
        self.assertTrue(any("is not in a place that may reach" in x for x in w), w)

    def test_one_word_meaning_two_rooms_warns(self):
        des = nyx_design(port=10701, area="Master Bedroom", label="Nyx bedroom")
        des["blocks"][1]["params"]["aliases"] = "bedroom"
        des["blocks"].append({"id": "nx2", "type": "nyx", "label": "Nyx office",
                              "params": {"port": 10702, "area": "Office", "aliases": "bedroom"}})
        des["wires"].append({"id": "w9", "from": "aec1|clean", "to": "nx2|listen"})
        w = compile_design(des, FakeInv(), TYPES).warnings
        self.assertTrue(any("bedroom already means Master Bedroom" in x for x in w), w)


if __name__ == "__main__":
    unittest.main()
