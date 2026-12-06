"""The Network page locks the patches the deployed design owns: /api/dsp/status "patches" lists every receiver the
design patches, with the wires it carries by label.

The house on 2026-12-06: *Living Room RX 2 <- Sleepy-Owl* carries wbv1 (the bedroom mic into the bedroom AEC) and wbv2
(the bedroom volume into the AEC's reference boost). The Routing tab showed that patch as a plain cell, so a click
broke both wires with no warning."""
import os, sys, unittest
from types import SimpleNamespace

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
sys.path.insert(0, os.path.dirname(__file__))
from owlnode.dsp.compiler import compile_design, receiver_wires, wire_ends  # noqa: E402
from test_compiler_senders import FakeInv, HUB, TYPES  # noqa: E402


def house():
    """The bedroom voice loop in miniature: two bedroom sources into hub blocks (one hub receiver carries both), the
    reply back to a bedroom block, and a hub-only wire."""
    inv = FakeInv(sats=("bedroom",), hub_rx=2)
    inv.node_transport["bedroom"]["senders"][0]["tags"]["urn:x-owl:channels"] = ["4"]   # two stereo slots, one stream
    mic = inv.block("pw:bedroom:mic")
    mic["label"], mic["source"] = "PCM2902 Audio Codec Analog Mono", "pipewire"
    design = {"name": "House",
              "devices": {"pw:bedroom:spk": {"label": "Bedroom speaker"}},
              "blocks": [{"id": "aecb", "type": "aec", "label": "Bedroom AEC"},
                         {"id": "refgb", "type": "gain", "label": "Bedroom reference boost"},
                         {"id": "volb", "type": "gain", "label": "Bedroom volume", "host": "bedroom"},
                         {"id": "vrepb", "type": "gain", "label": "Bedroom reply volume"},
                         {"id": "duckt", "type": "ducker", "host": "bedroom"}],
              "wires": [{"id": "wbv1", "from": "pw:bedroom:mic|out", "to": "aecb|mic"},
                        {"id": "wbv2", "from": "volb|out", "to": "refgb|in"},
                        {"id": "wbv4", "from": "refgb|out", "to": "aecb|reference"},
                        {"id": "wbv5", "from": "vrepb|out", "to": "duckt|sidechain"},
                        {"id": "wbt3", "from": "duckt|out", "to": "pw:bedroom:spk|in"}]}
    return design, inv


class Ownership(unittest.TestCase):
    def setUp(self):
        self.design, self.inv = house()
        self.d = compile_design(self.design, self.inv, TYPES)
        self.owners = receiver_wires(self.d)

    def test_one_hub_receiver_carries_both_bedroom_wires(self):
        hub_rx = [r["id"] for r in self.inv.hub_receivers]
        owned_hub = {rid: w for rid, w in self.owners.items() if rid in hub_rx}
        self.assertEqual(list(owned_hub.values()), [["wbv1", "wbv2"]], self.owners)
        self.assertEqual(set(owned_hub), {self.d.wire_rx["wbv1"]})

    def test_the_reply_owns_a_bedroom_receiver(self):
        sat_rx = {r["id"] for r in self.inv.node_transport["bedroom"]["receivers"]}
        self.assertEqual([w for rid, w in self.owners.items() if rid in sat_rx], [["wbv5"]])

    def test_receivers_the_design_does_not_use_are_not_owned(self):
        every = {r["id"] for r in self.inv.hub_receivers} | {r["id"] for r in self.inv.node_transport["bedroom"]["receivers"]}
        self.assertEqual(len(every - set(self.owners)), 2)           # one free receiver on each side stays hand-patchable
        self.assertEqual(set(self.owners), set(self.d.patches))     # every patch the deployer makes is owned, and only those

    def test_wires_on_one_machine_own_nothing(self):
        owned = {w for ws in self.owners.values() for w in ws}
        self.assertNotIn("wbv4", owned)                              # hub -> hub: a PipeWire link
        self.assertNotIn("wbt3", owned)                              # bedroom -> bedroom: a link in its share

    def test_ends_are_named_as_the_canvas_names_them(self):
        e = self.d.wire_ends
        # a device without a name in the design: the system's (the canvas strips only " Pro" and " Analog Stereo")
        self.assertEqual(e["wbv1"]["text"], "PCM2902 Audio Codec Analog Mono → Bedroom AEC")
        self.assertEqual(e["wbv1"]["detail"], "PCM2902 Audio Codec Analog Mono → Bedroom AEC · mic (voice to keep)")
        self.assertEqual(e["wbv2"]["text"], "Bedroom volume → Bedroom reference boost")
        self.assertEqual(e["wbv2"]["detail"], "Bedroom volume → Bedroom reference boost")    # gain: one port each side
        self.assertEqual(e["wbt3"]["to"]["label"], "Bedroom speaker")
        self.assertEqual(e["wbv5"]["to"]["label"], "Ducker")                                  # no label: the type's
        self.assertEqual(e["wbv5"]["to"]["port"], "sidechain")
        self.assertEqual((e["wbv1"]["from"]["host"], e["wbv1"]["to"]["host"]), ("bedroom", HUB))
        self.assertEqual((e["wbv2"]["from"]["host"], e["wbv5"]["to"]["host"]), ("bedroom", "bedroom"))

    def test_named_device(self):
        self.design["devices"]["pw:bedroom:mic"] = {"label": "Bedroom mic"}
        e = wire_ends(self.design, self.inv, TYPES, HUB)
        self.assertEqual(e["wbv1"]["text"], "Bedroom mic → Bedroom AEC")


class Labels(unittest.TestCase):
    def test_system_names_as_the_canvas_cleans_them(self):
        inv = FakeInv(sats=())
        inv.blocks = [{"id": "pw:hub:out", "host": HUB, "source": "pipewire", "class": "sink", "label": "Ryzen HD Audio Controller Pro",
                       "inputs": [{"id": "in", "label": "playback"}], "outputs": []},
                      {"id": "pw:hub:in", "host": HUB, "source": "pipewire", "class": "source", "label": "Ryzen HD Audio Controller Pro",
                       "inputs": [], "outputs": [{"id": "out", "label": "capture"}]},
                      {"id": "pw:hub:tv", "host": HUB, "source": "pipewire", "class": "source", "label": "Cubilux SPDIF Receiver Analog Stereo",
                       "inputs": [], "outputs": [{"id": "out", "label": "capture"}]}]
        e = wire_ends({"wires": [{"id": "a", "from": "pw:hub:in|out", "to": "pw:hub:out|in"},
                                 {"id": "b", "from": "pw:hub:tv|out", "to": "gone|in"},
                                 {"id": "c", "from": "pw:sat:alsa_input.usb-x|out", "to": "sap:abc|in"}]}, inv, TYPES, HUB)
        self.assertEqual(e["a"]["text"], "Ryzen HD Audio Controller (input) → Ryzen HD Audio Controller (output)")
        self.assertEqual(e["b"]["text"], "Cubilux SPDIF Receiver → gone")        # a block id the design no longer has
        self.assertEqual(e["c"]["text"], "alsa_input.usb-x → AES67 stream")     # gone from the inventory: its node name
        self.assertEqual(e["c"]["from"]["host"], "sat")

    def test_malformed_wires_do_not_raise(self):
        e = wire_ends({"wires": [{"id": "x", "from": None, "to": "nopipe"}, "junk"]}, FakeInv(sats=()), TYPES, HUB)
        self.assertEqual(e["x"]["text"], "None → nopipe")


class Status(unittest.TestCase):
    """Deployer._patch_owners: what /api/dsp/status adds to "patches"."""

    def dep(self, desired, receivers):
        from owlnode.dsp.deploy import Deployer as D
        dep = D.__new__(D)
        dep.desired = desired
        dep.inv = SimpleNamespace(receivers=receivers, senders={})
        return dep

    def test_patches_carry_their_wires(self):
        design, inv = house()
        design["devices"]["pw:bedroom:mic"] = {"label": "Bedroom mic"}
        d = compile_design(design, inv, TYPES)
        rid = d.wire_rx["wbv1"]
        pat = {r: {"want": s, "label": r[:8]} for r, s in d.patches.items()}
        self.dep(d, {})._patch_owners(pat)
        self.assertEqual([w["id"] for w in pat[rid]["wires"]], ["wbv1", "wbv2"])
        self.assertEqual([w["text"] for w in pat[rid]["wires"]],
                         ["Bedroom mic → Bedroom AEC", "Bedroom volume → Bedroom reference boost"])
        self.assertEqual(pat[rid]["wires"][0]["from"]["block"], "pw:bedroom:mic")
        self.assertTrue(all(p.get("wires") for p in pat.values()))

    def test_receivers_patched_with_our_own_sdp_are_owned_too(self):
        desired = SimpleNamespace(patches={}, wire_patch={"wc": "rxv"}, wire_ends={},
                                  raw_patches={"rxv": {"label": "Doorbell", "path": "owl-cam-cam1", "wire": "wc"}})
        pat = self.dep(desired, {"rxv": {"label": "WiseOwl video RX", "subscription": {"active": True, "sender_id": None}}})._patch_owners({})
        self.assertEqual(pat["rxv"]["sender_label"], "Doorbell")
        self.assertTrue(pat["rxv"]["sdp"] and pat["rxv"]["ok"] and pat["rxv"]["present"])
        self.assertIsNone(pat["rxv"]["want"])
        self.assertEqual(pat["rxv"]["wires"], [{"id": "wc", "text": "wc", "detail": "wc", "from": None, "to": None}])

    def test_nothing_deployed_owns_nothing(self):
        self.assertEqual(self.dep(SimpleNamespace(), {})._patch_owners({}), {})


if __name__ == "__main__":
    unittest.main()
