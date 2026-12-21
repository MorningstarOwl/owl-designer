"""The rooms payload: what owl_router learns from the design (area, spoken aliases, reach)."""
import json
import os
import sys
import unittest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
from owlnode.dsp.rooms import rooms_of, rooms_payload  # noqa: E402


def voice(**kw):
    base = {"block": "assist1", "label": "Living room", "port": 10700, "area": "Living Room",
            "aliases": [], "scope": "room"}
    base.update(kw)
    return base


class Rooms(unittest.TestCase):
    def test_a_room_carries_its_aliases_and_its_reach(self):
        r = rooms_of([voice(aliases=["lounge", " front room "], scope="house")])
        self.assertEqual(r, [{"area": "Living Room", "aliases": ["lounge", "front room"], "scope": "house",
                              "block": "assist1", "label": "Living room", "port": 10700}])

    def test_a_satellite_with_no_area_is_not_a_room(self):
        r = rooms_of([voice(area=""), voice(area=None, block="nx2", label="Nowhere")])
        self.assertEqual(r, [])

    def test_rooms_are_sorted_by_name_ignoring_case(self):
        r = rooms_of([voice(area="kitchen"), voice(area="Bedroom"), voice(area="attic")])
        self.assertEqual([x["area"] for x in r], ["attic", "Bedroom", "kitchen"])

    def test_scope_defaults_to_room_and_aliases_are_stripped(self):
        r = rooms_of([{"area": "Kitchen", "block": "k1", "port": 10701}])
        self.assertEqual(r[0]["scope"], "room")
        self.assertEqual(r[0]["aliases"], [])

    def test_the_payload_is_one_json_message_a_subscriber_can_read(self):
        p = rooms_payload("parliament", [voice(aliases=["lounge"])])
        d = json.loads(p)
        self.assertEqual(d["hub"], "parliament")
        self.assertEqual(d["rooms"][0]["aliases"], ["lounge"])
        self.assertNotIn("\n", p)                     # retained MQTT: one message, not a stream


if __name__ == "__main__":
    unittest.main()
