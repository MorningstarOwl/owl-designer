"""Stable device identity: a device keeps its block id when WirePlumber renames its node.

WirePlumber names a sound card's node <api>_<dir>.<device>.<profile> and appends .2, .3, ... when that name is taken,
also by a node it has not forgotten after a profile switch or a re-plug. On 2026-12-06 WiseOwl's three devices had
become ...hdmi-stereo.8, ...analog-stereo.39 and ...analog-stereo.38 while the design's layout still held them without
suffixes: a wire on any of them would have turned into a "not present" ghost next to an unwired copy. Block ids are now
the base name; the suffixed name is an alias, and a design's old id (with or without a suffix) still finds the device."""
import os, sys, unittest
from types import SimpleNamespace

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
from owlnode.dsp import blocks as B  # noqa: E402
from owlnode.dsp import pw  # noqa: E402
from owlnode.dsp.compiler import compile_design  # noqa: E402
from owlnode.dsp.inventory import Inventory, base_name, pw_blocks, resolve  # noqa: E402

TYPES = B.load([os.path.join(os.path.dirname(__file__), "..", "dsp", "blocks")])

HDMI = "alsa_output.pci-0000_c5_00.1.hdmi-stereo"
SPK = "alsa_output.pci-0000_c5_00.6.analog-stereo"
MIC = "alsa_input.pci-0000_c5_00.6.analog-stereo"


def graph(*nodes):
    """A pw.Graph of device nodes: (name, media.class, extra props); stereo ports for each."""
    objs, oid = [], 100
    for name, cls, props in nodes:
        nid = oid
        objs.append({"id": nid, "type": "PipeWire:Interface:Node",
                     "info": {"props": dict({"node.name": name, "media.class": cls, "device.api": "alsa",
                                             "node.description": name.split(".")[-1]}, **props)}})
        oid += 1
        dirs = ["in"] if cls == "Audio/Sink" else ["out"]
        if cls == "Audio/Sink":
            dirs.append("monitor")
        for d in dirs:
            for ch in range(2):
                objs.append({"id": oid, "type": "PipeWire:Interface:Port",
                             "info": {"props": {"node.id": nid, "port.name": f"{d}_{ch}", "port.id": ch,
                                                "port.direction": "in" if d == "in" else "out", "port.monitor": d == "monitor"}}})
                oid += 1
    return pw.Graph(objs)


class BaseName(unittest.TestCase):
    def test_wireplumber_suffix_after_the_profile_is_dropped(self):
        self.assertEqual(base_name(HDMI + ".8"), HDMI)
        self.assertEqual(base_name(SPK + ".39"), SPK)
        self.assertEqual(base_name(MIC + ".38"), MIC)
        self.assertEqual(base_name("alsa_input.usb-C-Media_Electronics_Inc._USB_Audio_Device-00.mono-fallback.2"),
                         "alsa_input.usb-C-Media_Electronics_Inc._USB_Audio_Device-00.mono-fallback")

    def test_names_without_a_suffix_are_kept(self):
        for n in (HDMI, "alsa_output.pci-0000_c5_00.6.pro-output-0", "alsa_output.platform-soc_107c000000_sound.stereo-fallback"):
            self.assertEqual(base_name(n), n)

    def test_a_device_part_is_never_taken_for_a_profile(self):
        # the last part before ".6" is the PCI device, not a profile: nothing is dropped
        self.assertEqual(base_name("alsa_output.pci-0000_c5_00.6"), "alsa_output.pci-0000_c5_00.6")
        # bluez nodes end in a codec/profile index, after an address
        self.assertEqual(base_name("bluez_output.00_1B_66_A1_B2_C3.1"), "bluez_output.00_1B_66_A1_B2_C3.1")
        # UCM profiles are not lower-case words
        self.assertEqual(base_name("alsa_output.pci-0000_00_1f.3.HiFi__Speaker__sink.2"), "alsa_output.pci-0000_00_1f.3.HiFi__Speaker__sink.2")

    def test_app_streams_keep_their_names(self):
        for n in ("SqueezeLite.2", "SqueezeLiteAnnounce", "aes67-tx-wiseowl", "owl-vol1-out.3"):
            self.assertEqual(base_name(n), n)

    def test_the_profile_prop_decides_when_present(self):
        self.assertEqual(base_name(SPK + ".39", {"device.profile.name": "analog-stereo"}), SPK)
        # a profile that does not end the stem: the digits are part of the name
        self.assertEqual(base_name(SPK + ".39", {"device.profile.name": "hdmi-stereo"}), SPK + ".39")


class InventoryIds(unittest.TestCase):
    def wiseowl(self):
        g = graph((HDMI + ".8", "Audio/Sink", {"alsa.card": 0}), (SPK + ".39", "Audio/Sink", {"alsa.card": 1}),
                  (MIC + ".38", "Audio/Source", {"alsa.card": 1}))
        return pw_blocks(g, "wiseowl", satellite=True)

    def test_ids_are_base_names_and_links_use_the_node_name(self):
        bs = {b["id"]: b for b in self.wiseowl()}
        self.assertEqual(set(bs), {f"pw:wiseowl:{HDMI}", f"pw:wiseowl:{SPK}", f"pw:wiseowl:{MIC}"})
        spk = bs[f"pw:wiseowl:{SPK}"]
        self.assertEqual(spk["node"], SPK + ".39")
        self.assertEqual(spk["inputs"][0]["pw"]["node"], SPK + ".39")
        self.assertEqual(spk["aliases"], [f"pw:wiseowl:{SPK}.39"])
        self.assertEqual(spk["ident"]["base"], SPK)

    def test_two_identical_devices_keep_their_suffixes(self):
        usb = "alsa_output.usb-Generic_USB_Audio-00.analog-stereo"
        bs = pw_blocks(graph((usb, "Audio/Sink", {}), (usb + ".2", "Audio/Sink", {})), "hub")
        self.assertEqual(sorted(b["id"] for b in bs), [f"pw:hub:{usb}", f"pw:hub:{usb}.2"])
        self.assertTrue(all(not b.get("aliases") for b in bs))

    def test_a_design_finds_a_device_under_any_name_it_had(self):
        bs = self.wiseowl()
        for old in (f"pw:wiseowl:{SPK}", f"pw:wiseowl:{SPK}.39", f"pw:wiseowl:{SPK}.12"):
            self.assertEqual((resolve(bs, old) or {}).get("node"), SPK + ".39", old)
        self.assertIsNone(resolve(bs, f"pw:sleepy-owl:{SPK}"))               # another machine's device is another device
        self.assertIsNone(resolve(bs, f"pw:wiseowl:{SPK.replace('output', 'input')}x"))

    def test_ambiguous_old_names_find_nothing(self):
        usb = "alsa_output.usb-Generic_USB_Audio-00.analog-stereo"
        bs = pw_blocks(graph((usb, "Audio/Sink", {}), (usb + ".2", "Audio/Sink", {})), "hub")
        self.assertEqual(resolve(bs, f"pw:hub:{usb}.2")["node"], usb + ".2")     # its exact name still works
        self.assertIsNone(resolve(bs, f"pw:hub:{usb}.5"))                       # but which one was ".5"?


class CompileWithRenamedDevices(unittest.TestCase):
    """A deployed design wired to the old names compiles to links with the names PipeWire uses now."""

    def inventory(self):
        inv = Inventory.__new__(Inventory)
        inv.cfg = SimpleNamespace(name="hub")
        inv.sats, inv.hub_senders, inv.hub_receivers, inv.node_transport = {}, [], [], {}
        inv.blocks = pw_blocks(graph((SPK + ".39", "Audio/Sink", {}), (MIC + ".38", "Audio/Source", {})), "hub")
        return inv

    def test_old_ids_compile_to_the_current_nodes(self):
        design = {"name": "t", "blocks": [{"id": "vol", "type": "gain"}],
                  "wires": [{"id": "a", "from": f"pw:hub:{MIC}|out", "to": "vol|in"},
                            {"id": "b", "from": "vol|out", "to": f"pw:hub:{SPK}.2|in"}]}
        d = compile_design(design, self.inventory(), TYPES)
        self.assertFalse(d.errors, d.errors)
        ends = {(l["src"]["node"], l["dst"]["node"]) for l in d.links if l["wire"] in ("a", "b")}
        self.assertEqual(ends, {(MIC + ".38", "owl-vol-in"), ("owl-vol-out", SPK + ".39")})


if __name__ == "__main__":
    unittest.main()
