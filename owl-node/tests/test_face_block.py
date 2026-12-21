"""The clients registry and the face block: the design says what the screen is, and the screen asks.

`face` is a block with no ports and no process — a program on a desktop that belongs to the design. The compiler records
it in `d.clients` and refuses a face that follows something that is not a Nyx; `/api/dsp/client` answers it with that
assistant's satellite identity, room and port. These tests pin the compiler half and the registry's staleness rule.
"""
import os
import sys
import time
import unittest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
from owlnode.dsp.clients import STALE_S, Clients  # noqa: E402
from owlnode.dsp.compiler import CompileError, compile_design  # noqa: E402
from test_compiler_senders import HUB, TYPES, FakeInv  # noqa: E402


def design(face_params=None, with_nyx=True):
    blocks = [{"id": "aec1", "type": "aec", "label": "AEC"},
              {"id": "rep", "type": "gain", "label": "Reply volume"},
              {"id": "face1", "type": "face", "label": "Nyx face", "host": HUB,
               "params": face_params if face_params is not None else {"nyx": "nx", "alarm_block": "alarm1"}}]
    wires = [{"id": "w0", "from": "rep|out", "to": f"pw:{HUB}:spk|in"}]
    if with_nyx:
        blocks.insert(1, {"id": "nx", "type": "nyx", "label": "Nyx",
                          "params": {"port": 10701, "area": "Master Bedroom"}})
        wires += [{"id": "w1", "from": "aec1|clean", "to": "nx|listen"},
                  {"id": "w2", "from": "nx|reply", "to": "rep|in"}]
    return {"name": "house", "blocks": blocks, "wires": wires}


class FaceBlock(unittest.TestCase):
    def test_a_face_is_a_client_block_with_no_nodes_and_no_process(self):
        d = compile_design(design(), FakeInv(), TYPES)
        self.assertFalse([e for e in d.errors])
        c = d.clients["face1"]
        self.assertEqual(c["nyx"], "nx")
        self.assertEqual(c["params"]["alarm_block"], "alarm1")
        self.assertNotIn("face1", d.procs)                  # nothing to run on the hub
        self.assertFalse(d.block_nodes.get("face1"))        # and nothing in the graph

    def test_a_face_following_something_that_is_not_a_nyx_is_an_error(self):
        with self.assertRaises(CompileError) as e:
            compile_design(design({"nyx": "rep"}), FakeInv(), TYPES)
        self.assertIn("is not a Nyx", str(e.exception))

    def test_a_face_following_a_block_that_does_not_exist_is_an_error(self):
        with self.assertRaises(CompileError) as e:
            compile_design(design({"nyx": "nx9"}), FakeInv(), TYPES)
        self.assertIn("not a block of this design", str(e.exception))

    def test_a_face_with_no_nyx_warns(self):
        d = compile_design(design({"nyx": ""}), FakeInv(), TYPES)
        self.assertTrue(any("follows nothing" in w for w in d.warnings), d.warnings)


class Registry(unittest.TestCase):
    def test_a_beat_is_a_client_that_is_here(self):
        c = Clients(log=lambda *a: None)
        c.beat("face1", host="parliament", app="owl-avatar")
        st = c.status()
        self.assertEqual([x["block"] for x in st], ["face1"])
        self.assertFalse(st[0]["stale"])

    def test_silence_makes_it_stale_not_gone(self):
        c = Clients(log=lambda *a: None)
        c.beat("face1")
        c._c["face1"]["seen"] -= STALE_S + 1        # the clock moved on
        self.assertTrue(c.status()[0]["stale"])

    def test_a_second_app_on_one_block_is_logged(self):
        said = []
        c = Clients(log=lambda *a: said.append(" ".join(str(x) for x in a)))
        c.beat("face1", app="owl-avatar")
        c.beat("face1", app="something-else")
        self.assertTrue(any("owl-avatar -> something-else" in s for s in said), said)

    def test_beats_are_cheap(self):
        c = Clients(log=lambda *a: None)
        t0 = time.time()
        for _ in range(1000):
            c.beat("face1")
        self.assertLess(time.time() - t0, 1.0)


if __name__ == "__main__":
    unittest.main()
