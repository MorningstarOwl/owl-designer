"""What is on each TV, and turning a TV on for a cast."""
import os, sys, time, unittest
from unittest import mock
from types import SimpleNamespace

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
from owlnode.dsp import blocks as B, tv as T  # noqa: E402

TYPES = B.load([os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "dsp", "blocks")])
TV = "media_player.a_tv"


class FakeHome:
    def __init__(self, state="off", source="AV", inputs=()):
        self.s, self.source, self.did, self.inputs = state, source, [], list(inputs)

    def state(self, entity):
        return {"state": self.s, "attributes": {"source": self.source, **({"source_list": self.inputs} if self.inputs else {})}}

    def call(self, domain, service, data):
        self.did.append((domain, service, data))
        if service == "turn_on":
            self.s = "on"
        else:
            self.source = data["source"]


class Tv(unittest.TestCase):
    def setUp(self):
        self.enterContext(mock.patch.object(T, "RETRY_S", 0.01))

    def make(self, home, port=None, **params):
        b = {"id": "tv", "type": "screen", "label": "A TV", "params": dict({"tv": TV, "tv_input": "HDMI 1", "rest": "Nothing"}, **params)}
        dep = SimpleNamespace(design={"blocks": [b], "wires": []}, desired=SimpleNamespace(screens={"tv": "192.0.2.3"}))
        self.said = []
        s = T.Screens(dep, TYPES, home, log=self.said.append, follow=lambda a, on_change: SimpleNamespace(now=None, start=lambda: None, stop=lambda: None), port=lambda host: port)
        s.sync()
        return s

    def settle(self, s):
        end = time.monotonic() + 5
        while s.waking and time.monotonic() < end:
            time.sleep(0.01)
        self.assertFalse(s.waking)

    def test_a_cast_turns_the_tv_on_and_picks_its_input(self):
        h = FakeHome()
        s = self.make(h)
        for d in ({"on": "in1", "how": "rest"}, {"on": "Phone", "how": "cast"}):
            s.heard("tv", d)
        self.settle(s)
        self.assertEqual(h.did, [("media_player", "turn_on", {"entity_id": TV}), ("media_player", "select_source", {"entity_id": TV, "source": "HDMI 1"})])

    def test_an_input_that_was_renamed_since(self):
        """The design says "Nintendo Switch"; the TV calls that input HDMI 2 now, and the cable says it is the second."""
        for port, inputs, name, goes in ((2, ["HDMI\xa01", "HDMI\xa02"], "Nintendo Switch", "HDMI\xa02"),
                                         (2, ["HDMI 1", "HDMI 2", "PC"], "PC", "PC"),            # its own name is still there: that one
                                         (3, ["HDMI 1", "HDMI 2", "PC"], "Old", "Old"),          # no way to tell: as before
                                         (None, ["HDMI 1", "HDMI 2"], "Old", "Old")):
            h = FakeHome("on", "AV", inputs)
            s = self.make(h, port, tv_input=name)
            s.wake("tv")
            self.settle(s)
            self.assertEqual(h.did, [("media_player", "select_source", {"entity_id": TV, "source": goes})], name)

    def test_only_what_begins_now_does(self):
        h = FakeHome()
        s = self.make(h)
        for d in ({"on": "Phone", "how": "cast"}, None, {"on": "Phone", "how": "cast"}, {"on": "in1", "how": "rest"}, {"on": "in1", "how": "chosen"}):
            s.heard("tv", d)                                        # the hub started in the middle of a cast; the node was away
        self.settle(s)
        self.assertEqual(h.did, [])

    def test_a_tv_that_is_right_already_is_left_alone(self):
        h = FakeHome("on", "HDMI 1")
        s = self.make(h)
        s.wake("tv")
        self.settle(s)
        self.assertEqual(h.did, [])

    def test_it_can_be_off_or_unset(self):
        for p in ({"tv_on": False}, {"tv": ""}):
            h = FakeHome()
            s = self.make(h, **p)
            s.wake("tv")
            self.settle(s)
            self.assertEqual(h.did, [])

    def test_an_error_is_said(self):
        h = FakeHome()
        h.state = lambda e: (_ for _ in ()).throw(T.HaError("no Home Assistant"))
        s = self.make(h)
        s.wake("tv")
        self.settle(s)
        self.assertEqual(self.said, [f"{TV}: no Home Assistant"])

    def test_the_listing_uses_names(self):
        s = self.make(FakeHome())
        self.assertEqual(s.listing(), {"tv": {"label": "A TV", "on": None, "how": None}})
        s.now["tv"][1].now = {"on": "Phone", "how": "cast"}
        self.assertEqual(s.listing()["tv"]["on"], "Phone")


if __name__ == "__main__":
    unittest.main()
